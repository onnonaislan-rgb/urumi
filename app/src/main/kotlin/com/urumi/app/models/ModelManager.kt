package com.urumi.app.models

import android.content.Context
import android.os.SystemClock
import com.urumi.app.inference.InferenceEngine
import com.urumi.app.performance.DeviceResourceManager
import com.urumi.app.settings.SettingsManager
import com.urumi.core.DownloadResult
import com.urumi.core.ModelDownloader
import com.urumi.core.ModelStore
import com.urumi.core.Models
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Single source of truth for the model: files on disk, download and engine. */
class ModelManager(
    private val context: Context,
    private val engine: InferenceEngine,
    private val settings: SettingsManager,
    private val resources: DeviceResourceManager,
) {
    val spec = Models.LFM25_350M_Q4_0
    private val store = ModelStore(File(context.filesDir, "models"), spec)
    private val downloader = ModelDownloader()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    private val pauseRequested = AtomicBoolean(false)

    private val _state = MutableStateFlow<ModelState>(ModelState.Starting(LaunchStage.INITIALIZING))
    val state: StateFlow<ModelState> = _state.asStateFlow()

    init {
        engine.loader = ::ensureLoaded
    }

    /** Size of the installed model, or the expected size before download. */
    val modelBytes: Long get() = store.installedBytes().takeIf { it > 0 } ?: spec.approxBytes

    /** Reloads a model that was released to free memory. */
    private suspend fun ensureLoaded() {
        if (engine.isLoaded) return
        mutex.withLock {
            check(store.isInstalled()) { "The AI model is not installed." }
            loadEngine()
        }
    }

    /** Applies a changed RAM budget or context size. */
    fun applyResources() = launchLocked {
        if (!engine.isLoaded) return@launchLocked
        val plan = resources.plan(settings.current, modelBytes)
        if (plan.contextTokens == engine.contextSize) return@launchLocked
        engine.cancel()
        engine.unload()
        startEngine()
    }

    fun releaseMemory() = launchLocked { engine.unload() }

    fun initialize() = launchLocked {
        settings.awaitLoaded()
        _state.value = ModelState.Starting(LaunchStage.CHECKING)
        val installed = try {
            withContext(Dispatchers.IO) {
                store.ensureDir()
                store.recoverUnmarked()
            }
        } catch (e: Exception) {
            _state.value = ModelState.Missing(e.message)
            return@launchLocked
        }
        if (installed) {
            startEngine()
        } else {
            showNotInstalled(null)
        }
    }

    fun retryLoad() = launchLocked { startEngine() }

    fun requestPause() {
        val current = _state.value as? ModelState.Downloading ?: return
        pauseRequested.set(true)
        _state.value = current.copy(pausing = true)
    }

    /** Downloads (or resumes) the model, then loads it. Called by DownloadService. */
    suspend fun download() = mutex.withLock {
        pauseRequested.set(false)
        val replacing = withContext(Dispatchers.IO) { store.isInstalled() }
        _state.value = ModelState.Downloading(store.partialBytes(), spec.approxBytes, 0, replacing)
        var error: String? = null
        val result = try {
            withContext(Dispatchers.IO) { runDownload(replacing) }
        } catch (e: Exception) {
            if (!pauseRequested.get()) error = e.message ?: "Download failed"
            DownloadResult.PAUSED
        }
        if (result == DownloadResult.COMPLETED) {
            engine.unload()
            startEngine()
        } else if (replacing) {
            startEngine(error)
        } else {
            showNotInstalled(error)
        }
    }

    private fun runDownload(replacing: Boolean): DownloadResult {
        var lastTime = SystemClock.elapsedRealtime()
        var lastBytes = store.partialBytes()
        var speed = 0L
        return downloader.download(
            store,
            shouldPause = { pauseRequested.get() },
            onProgress = { done, total ->
                val now = SystemClock.elapsedRealtime()
                val elapsed = now - lastTime
                if (elapsed >= 500 || done == total) {
                    if (elapsed > 0) speed = ((done - lastBytes) * 1000 / elapsed).coerceAtLeast(0)
                    lastTime = now
                    lastBytes = done
                    _state.value = ModelState.Downloading(done, total, speed, replacing, pauseRequested.get())
                }
            },
            onVerifying = { _state.value = ModelState.Verifying },
        )
    }

    /** Throws away an unfinished download. An installed model is kept. */
    fun discardPartial() = launchLocked {
        withContext(Dispatchers.IO) { store.discardPartial() }
        when (val current = _state.value) {
            is ModelState.Ready -> _state.value = current.copy(partialBytes = 0, notice = null)
            is ModelState.LoadFailed -> _state.value = current.copy(partialBytes = 0)
            else -> _state.value = ModelState.Missing()
        }
    }

    fun deleteModel() = launchLocked {
        engine.cancel()
        engine.unload()
        try {
            withContext(Dispatchers.IO) { store.deleteAll() }
            _state.value = ModelState.Missing()
        } catch (e: Exception) {
            _state.value = ModelState.LoadFailed(e.message ?: "Delete failed", store.installedBytes())
        }
    }

    private fun showNotInstalled(error: String?) {
        val partial = store.partialBytes()
        _state.value = if (partial > 0) ModelState.Paused(partial, error) else ModelState.Missing(error)
    }

    private suspend fun startEngine(notice: String? = null) {
        if (!engine.isLoaded) _state.value = ModelState.Starting(LaunchStage.ENGINE)
        _state.value = try {
            val description = loadEngine()
            ModelState.Ready(description, store.installedBytes(), store.partialBytes(), notice)
        } catch (e: Throwable) {
            // Throwable: a missing native library raises an Error, not an Exception.
            ModelState.LoadFailed(e.message ?: e.javaClass.simpleName, store.installedBytes(), store.partialBytes())
        }
    }

    private suspend fun loadEngine(): String {
        val plan = resources.plan(settings.current, modelBytes)
        if (!engine.isLoaded) {
            check(plan.supported) { "This phone does not have enough memory to run the model." }
            val free = resources.memory().availMem
            val needed = store.installedBytes() + 150_000_000L
            check(free >= needed) {
                "Not enough free memory (${free / 1_000_000} MB free, about ${needed / 1_000_000} MB needed). " +
                    "Close other apps and retry."
            }
        }
        return try {
            engine.load(store.modelFile, spec.architecture, plan.contextTokens, plan.batchSize)
        } catch (e: RuntimeException) {
            if (plan.contextTokens <= 1024) throw e
            engine.load(store.modelFile, spec.architecture, 1024, 128) // smallest working size
        }
    }

    private fun launchLocked(block: suspend () -> Unit) {
        scope.launch { mutex.withLock { block() } }
    }
}

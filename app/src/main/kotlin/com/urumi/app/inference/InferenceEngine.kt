package com.urumi.app.inference

import com.urumi.core.chat.GenerationParams
import com.urumi.core.chat.GenerationStats
import com.urumi.core.chat.TextEngine
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** Owns the single native model instance. Native calls run on one thread; only cancel() does not. */
class InferenceEngine : TextEngine {
    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val lock = Any()

    @Volatile private var handle = 0L
    private var description = ""

    @Volatile override var contextSize = 2048
        private set

    @Volatile var tokensPerSecond = 0f
        private set

    /** Set by ModelManager so that chat can reload a released model. */
    var loader: suspend () -> Unit = {}

    val isLoaded: Boolean get() = handle != 0L

    /** Loads the model once and returns its description. Throws if llama.cpp cannot load it. */
    suspend fun load(model: File, architecture: String, context: Int, batch: Int): String = withContext(dispatcher) {
        if (handle == 0L) {
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
            val loaded = NativeLlama.load(model.absolutePath, architecture, context, batch, threads)
            contextSize = NativeLlama.contextSize(loaded)
            description = NativeLlama.describe(loaded)
            synchronized(lock) { handle = loaded }
        }
        description
    }

    suspend fun unload(): Unit = withContext(dispatcher) {
        synchronized(lock) {
            if (handle != 0L) {
                NativeLlama.free(handle)
                handle = 0L
            }
        }
    }

    override suspend fun ensureLoaded() = loader()

    override suspend fun countTokens(text: String): Int = withContext(dispatcher) {
        NativeLlama.countTokens(required(), text.toByteArray())
    }

    override suspend fun generate(prompt: String, params: GenerationParams, onText: (String) -> Unit): GenerationStats =
        withContext(dispatcher) {
            val result = NativeLlama.generate(
                required(), prompt.toByteArray(), params.maxTokens,
                params.temperature, params.topK, params.topP, params.repetitionPenalty,
                object : NativeLlama.Callback {
                    override fun onBytes(bytes: ByteArray) = onText(bytes.decodeToString())
                },
            )
            tokensPerSecond = if (result[1] > 0) result[0] * 1000f / result[1] else 0f
            GenerationStats(result[0], tokensPerSecond, result[2] == 1)
        }

    override fun cancel() = synchronized(lock) {
        if (handle != 0L) NativeLlama.cancel(handle)
    }

    private fun required(): Long {
        check(handle != 0L) { "The AI model is not loaded" }
        return handle
    }
}

package com.urumi.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.urumi.app.UrumiApp
import com.urumi.app.models.LaunchStage
import com.urumi.app.models.ModelManager
import com.urumi.app.models.ModelState
import kotlinx.coroutines.delay

@Composable
fun UrumiRoot(app: UrumiApp, onDownload: () -> Unit) {
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    UrumiTheme(settings.theme, settings.accent) {
        Surface(Modifier.fillMaxSize()) {
            val model by app.modelManager.state.collectAsStateWithLifecycle()
            val auth by app.auth.state.collectAsStateWithLifecycle()
            var page by rememberSaveable { mutableStateOf("chat") }

            // Show "Ready" briefly, only after a real start-up succeeded.
            var starting by remember { mutableStateOf(model is ModelState.Starting) }
            LaunchedEffect(model) {
                if (starting && model !is ModelState.Starting) {
                    if (model is ModelState.Ready) delay(600)
                    starting = false
                }
            }

            val current = model
            when {
                !auth.ready -> LaunchScreen(LaunchStage.INITIALIZING.ordinal)
                current is ModelState.Starting -> LaunchScreen(current.stage.ordinal)
                starting && current is ModelState.Ready -> LaunchScreen(LaunchStage.entries.size)
                app.auth.required && (auth.session == null || auth.recovery) -> AuthScreen(app.auth)
                page == "settings" -> {
                    BackHandler { page = "chat" }
                    SettingsScreen(app, onDownload) { page = "chat" }
                }
                page == "memory" -> {
                    BackHandler { page = "chat" }
                    MemoryScreen(app) { page = "chat" }
                }
                current is ModelState.Ready -> ChatScreen(app, current.notice, { page = "settings" }, { page = "memory" })
                else -> ModelScreen(app.modelManager, current, onDownload) { page = "settings" }
            }
        }
    }
}

@Composable
private fun LaunchScreen(step: Int) = Centered {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "alpha",
    )
    val ready = step >= LaunchStage.entries.size
    Logo(Modifier.alpha(if (ready) 1f else pulse))
    Title("URUMI 4.0")
    LinearProgressIndicator(progress = { step.toFloat() / LaunchStage.entries.size }, modifier = Modifier.fillMaxWidth())
    Text(if (ready) "Ready" else "${LaunchStage.entries[step].label}…")
}

@Composable
private fun ModelScreen(
    manager: ModelManager, state: ModelState, onDownload: () -> Unit, openSettings: () -> Unit,
) {
    when (state) {
        is ModelState.Missing -> DownloadScreen(manager, state.error) {
            Button(onDownload, Modifier.fillMaxWidth()) { Text(if (state.error == null) "Download" else "Retry") }
            TextButton(openSettings) { Text("Settings") }
        }
        is ModelState.Paused -> DownloadScreen(manager, state.error) {
            Progress(state.done, manager.spec.approxBytes)
            Text("Paused at ${mb(state.done)} of about ${mb(manager.spec.approxBytes)}")
            Button(onDownload, Modifier.fillMaxWidth()) { Text("Resume") }
            TextButton({ manager.discardPartial() }) { Text("Cancel download") }
        }
        is ModelState.Downloading -> DownloadScreen(manager, null) {
            Progress(state.done, state.total)
            Text("${mb(state.done)} of ${mb(state.total)}  ·  ${mb(state.bytesPerSecond)}/s")
            OutlinedButton({ manager.requestPause() }, Modifier.fillMaxWidth(), enabled = !state.pausing) {
                Text(if (state.pausing) "Pausing…" else if (state.replacing) "Pause and keep current model" else "Pause")
            }
        }
        ModelState.Verifying -> DownloadScreen(manager, null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Verifying download…")
        }
        is ModelState.LoadFailed -> Centered {
            Logo()
            Title("AI engine did not start")
            ErrorText(state.message)
            Button({ manager.retryLoad() }) { Text("Retry") }
            OutlinedButton(openSettings) { Text("Settings") }
        }
        is ModelState.Starting, is ModelState.Ready -> Unit
    }
}

@Composable
private fun DownloadScreen(manager: ModelManager, error: String?, actions: @Composable ColumnScope.() -> Unit) =
    Centered {
        Logo()
        Title("Download AI Brain")
        Info("Model", manager.spec.displayName)
        Info("Quantization", manager.spec.quantization)
        Info("Download size", "about ${mb(manager.spec.approxBytes)}")
        Info("Source", "Hugging Face (LiquidAI)")
        Text("Downloaded once and stored privately on this phone. Wi-Fi is recommended.", textAlign = TextAlign.Center)
        error?.let { ErrorText(it) }
        actions()
    }

@Composable
private fun Progress(done: Long, total: Long) = LinearProgressIndicator(
    progress = { if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f },
    modifier = Modifier.fillMaxWidth(),
)

package com.urumi.app.models

enum class LaunchStage(val label: String) {
    INITIALIZING("Initializing Urumi"),
    CHECKING("Checking local model"),
    ENGINE("Initializing AI engine"),
}

sealed interface ModelState {
    data class Starting(val stage: LaunchStage) : ModelState

    /** No model and nothing partly downloaded. */
    data class Missing(val error: String? = null) : ModelState

    /** An unfinished first download. */
    data class Paused(val done: Long, val error: String? = null) : ModelState

    data class Downloading(
        val done: Long,
        val total: Long,
        val bytesPerSecond: Long,
        val replacing: Boolean,
        val pausing: Boolean = false,
    ) : ModelState

    data object Verifying : ModelState

    /** The model is loaded in llama.cpp. partialBytes > 0 means a re-download is unfinished. */
    data class Ready(
        val description: String,
        val sizeBytes: Long,
        val partialBytes: Long = 0,
        val notice: String? = null,
    ) : ModelState

    /** The file is installed but the engine did not start. */
    data class LoadFailed(val message: String, val sizeBytes: Long, val partialBytes: Long = 0) : ModelState
}

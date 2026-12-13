package com.urumi.core

/** A downloadable GGUF model. The SHA-256 is what decides whether a download is accepted. */
data class ModelSpec(
    val displayName: String,
    val quantization: String,
    val fileName: String,
    val url: String,
    val sha256: String,
    /** Rounded size, for display only. The exact size comes from the server. */
    val approxBytes: Long,
    val architecture: String,
)

object Models {
    private const val REVISION = "bb7ee58b243e4cede04187e323e760b04f8a0091"

    val LFM25_350M_Q4_0 = ModelSpec(
        displayName = "LFM2.5-350M",
        quantization = "Q4_0",
        fileName = "LFM2.5-350M-Q4_0.gguf",
        url = "https://huggingface.co/LiquidAI/LFM2.5-350M-GGUF/resolve/$REVISION/LFM2.5-350M-Q4_0.gguf",
        sha256 = "85e32858daafad55b7bcd6b97a1343ee0661188e8036f9862d14d6b563142f50",
        approxBytes = 219_000_000L,
        architecture = "lfm2",
    )
}

package com.urumi.core.performance

data class RamPlan(
    val minMb: Int,
    val recommendedMb: Int,
    val maxMb: Int,
    /** The requested budget limited to minMb..maxMb. */
    val budgetMb: Int,
    val contextTokens: Int,
    val batchSize: Int,
    val estimatedMb: Int,
    /** False when this device cannot run the model at all. */
    val supported: Boolean,
)

/**
 * Android does not let an app reserve RAM. The budget only decides how large the
 * llama.cpp context and batch are; the numbers here are estimates.
 */
object RamPlanner {
    private const val RUNTIME_MB = 130      // app, Compose and llama.cpp buffers
    private const val KB_PER_TOKEN = 24     // conservative KV cache + work memory per context token
    private const val HARD_MAX_MB = 1536
    val CONTEXTS = listOf(1024, 2048, 4096, 8192, 16384)

    fun estimateMb(modelBytes: Long, context: Int): Int =
        (modelBytes / 1_048_576).toInt() + RUNTIME_MB + context * KB_PER_TOKEN / 1024

    fun plan(
        totalBytes: Long,
        availableBytes: Long,
        modelBytes: Long,
        requestedMb: Int,
        requestedContext: Int = 0,
        automatic: Boolean = true,
    ): RamPlan {
        val totalMb = (totalBytes / 1_048_576).toInt()
        val availableMb = (availableBytes / 1_048_576).toInt()
        val minMb = roundUp(estimateMb(modelBytes, CONTEXTS.first()))
        // At most 35% of physical memory, so the system and other apps keep working.
        val deviceMax = minOf(HARD_MAX_MB, totalMb * 35 / 100 / 64 * 64)
        val supported = deviceMax >= minMb
        val maxMb = maxOf(minMb, deviceMax)
        val recommended = (totalMb / 8 / 64 * 64).coerceIn(minMb, minOf(maxMb, 1024).coerceAtLeast(minMb))
        val budget = requestedMb.coerceIn(minMb, maxMb)
        // With automatic management, never plan beyond what is free right now.
        val limit = if (automatic) minOf(budget, maxOf(minMb, availableMb - 200)) else budget
        val byTier = when {
            limit < 600 -> 2048
            limit < 900 -> 4096
            limit < 1300 -> 8192
            else -> 16384
        }
        val wanted = if (requestedContext == 0) byTier else requestedContext
        val context = CONTEXTS.lastOrNull { it <= wanted && estimateMb(modelBytes, it) <= limit } ?: CONTEXTS.first()
        return RamPlan(
            minMb, recommended, maxMb, budget, context,
            batchSize = if (context <= 2048) 128 else 256,
            estimatedMb = estimateMb(modelBytes, context),
            supported = supported,
        )
    }

    private fun roundUp(mb: Int) = (mb + 63) / 64 * 64
}

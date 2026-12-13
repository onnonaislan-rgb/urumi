package com.urumi.app.inference

/** JNI entry points implemented in cpp/urumi_jni.cpp. Only cancel() may be called concurrently. */
object NativeLlama {
    init {
        System.loadLibrary("urumi")
    }

    /** Receives generated text as complete UTF-8 chunks, on the calling thread. */
    interface Callback {
        fun onBytes(bytes: ByteArray)
    }

    /** Returns an engine handle, or throws RuntimeException with the reason. */
    external fun load(path: String, expectedArch: String, contextSize: Int, batchSize: Int, threads: Int): Long

    external fun describe(handle: Long): String

    external fun contextSize(handle: Long): Int

    external fun countTokens(handle: Long, utf8: ByteArray): Int

    /** Returns {generated tokens, generation milliseconds, 1 if the token limit was hit}. */
    external fun generate(
        handle: Long, prompt: ByteArray, maxTokens: Int,
        temperature: Float, topK: Int, topP: Float, repetitionPenalty: Float, callback: Callback,
    ): IntArray

    external fun cancel(handle: Long)

    external fun free(handle: Long)
}

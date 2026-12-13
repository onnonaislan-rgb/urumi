package com.urumi.core.chat

/** Builds the ChatML prompt used by LFM2.5. The BOS token is added by the tokenizer. */
object PromptBuilder {
    private val SPECIAL = Regex("<\\|[^<>|]{0,40}\\|>")

    /** Removes control tokens so user or web text cannot open a new chat turn. */
    fun sanitize(text: String): String {
        var current = text
        while (true) {
            val next = SPECIAL.replace(current, "")
            if (next == current) return next
            current = next
        }
    }

    private fun turn(role: String, text: String) = "<|im_start|>$role\n${sanitize(text).trim()}<|im_end|>\n"

    data class Result(val prompt: String, val droppedMessages: Int)

    /**
     * Keeps the newest messages that fit in contextSize - responseReserve.
     * The last message (the current question) is always kept, shortened if necessary.
     */
    fun build(
        system: String,
        history: List<Message>,
        contextSize: Int,
        responseReserve: Int,
        countTokens: (String) -> Int,
        /** Reference text placed in front of the current question only. */
        reference: String = "",
    ): Result {
        require(history.isNotEmpty())
        val budget = contextSize - responseReserve.coerceAtMost(contextSize / 2) - 16
        val head = turn("system", system)
        val tail = "<|im_start|>assistant\n"
        var used = countTokens(head) + countTokens(tail)

        var question = history.last().text
        var ref = reference
        fun current() = turn("user", if (ref.isEmpty()) question else "$ref\n\nQuestion: $question")
        while (used + countTokens(current()) > budget) {
            if (ref.isNotEmpty()) {
                ref = if (ref.length > 400) ref.take(ref.length / 2) else ""
            } else if (question.length > 200) {
                question = question.take(question.length * 3 / 4)
            } else {
                break
            }
        }
        val last = current()
        used += countTokens(last)

        val kept = ArrayDeque<String>()
        var index = history.size - 2
        while (index >= 0) {
            val m = history[index]
            val text = turn(if (m.role == Role.USER) "user" else "assistant", m.text)
            val cost = countTokens(text)
            if (used + cost > budget) break
            used += cost
            kept.addFirst(text)
            index--
        }
        return Result(head + kept.joinToString("") + last + tail, index + 1)
    }
}

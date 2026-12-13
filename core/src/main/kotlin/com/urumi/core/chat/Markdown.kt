package com.urumi.core.chat

sealed interface Block {
    data class Paragraph(val spans: List<Span>) : Block
    data class Heading(val level: Int, val spans: List<Span>) : Block
    data class Bullet(val marker: String, val spans: List<Span>) : Block
    data class Code(val language: String, val code: String) : Block
}

data class Span(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false, val url: String? = null)

/** The subset of Markdown a chat model normally produces. Unclosed code fences work while streaming. */
object Markdown {
    private val INLINE = Regex("""`([^`\n]+)`|\*\*([^\n]+?)\*\*|(?<![*\w])\*([^*\n]+)\*(?![*\w])|\[([^\]\n]+)]\((https://[^)\s]+)\)""")
    private val BULLET = Regex("""^\s*([-*•]|\d{1,3}[.)])\s+(.*)$""")
    private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")

    fun parse(text: String): List<Block> {
        val blocks = mutableListOf<Block>()
        val paragraph = StringBuilder()
        fun flush() {
            if (paragraph.isNotEmpty()) blocks += Block.Paragraph(inline(paragraph.toString()))
            paragraph.clear()
        }
        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.trimStart().startsWith("```")) {
                flush()
                val language = line.trim().removePrefix("```").trim()
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) code += lines[i++]
                blocks += Block.Code(language, code.joinToString("\n"))
            } else if (line.isBlank()) {
                flush()
            } else {
                val heading = HEADING.find(line)
                val bullet = BULLET.find(line)
                when {
                    heading != null -> {
                        flush()
                        blocks += Block.Heading(heading.groupValues[1].length, inline(heading.groupValues[2]))
                    }
                    bullet != null -> {
                        flush()
                        val marker = bullet.groupValues[1].let { if (it.first().isDigit()) it else "•" }
                        blocks += Block.Bullet(marker, inline(bullet.groupValues[2]))
                    }
                    else -> {
                        if (paragraph.isNotEmpty()) paragraph.append('\n')
                        paragraph.append(line)
                    }
                }
            }
            i++
        }
        flush()
        return blocks
    }

    fun inline(text: String): List<Span> {
        val spans = mutableListOf<Span>()
        var at = 0
        for (m in INLINE.findAll(text)) {
            if (m.range.first > at) spans += Span(text.substring(at, m.range.first))
            val g = m.groups
            spans += when {
                g[1] != null -> Span(g[1]!!.value, code = true)
                g[2] != null -> Span(g[2]!!.value, bold = true)
                g[3] != null -> Span(g[3]!!.value, italic = true)
                else -> Span(g[4]!!.value, url = g[5]!!.value)
            }
            at = m.range.last + 1
        }
        if (at < text.length) spans += Span(text.substring(at))
        return spans
    }
}

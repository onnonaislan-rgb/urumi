package com.urumi.core.memory

import com.google.gson.Gson
import com.urumi.core.chat.writeAtomically
import java.io.File
import java.util.UUID

data class Memory(val id: String = UUID.randomUUID().toString(), val text: String = "", val created: Long = 0)

/** Long-term memories the user approved. Stored in one JSON file on the device. */
class MemoryStore(private val file: File) {
    private val gson = Gson()

    @Synchronized
    fun all(): List<Memory> =
        runCatching { gson.fromJson(file.readText(), Array<Memory>::class.java).toList() }.getOrDefault(emptyList())

    /** Returns null for blank or duplicate text. */
    @Synchronized
    fun add(text: String, now: Long): Memory? {
        val clean = text.trim().take(MAX_LENGTH)
        val current = all()
        if (clean.isEmpty() || current.any { it.text.equals(clean, ignoreCase = true) }) return null
        val memory = Memory(text = clean, created = now)
        save((current + memory).takeLast(MAX_ITEMS))
        return memory
    }

    @Synchronized
    fun update(id: String, text: String) {
        val clean = text.trim().take(MAX_LENGTH)
        if (clean.isNotEmpty()) save(all().map { if (it.id == id) it.copy(text = clean) else it })
    }

    @Synchronized
    fun delete(id: String) = save(all().filterNot { it.id == id })

    @Synchronized
    fun clear() {
        file.delete()
    }

    /** Memories sharing words with the question come first, then the newest, within maxChars. */
    fun relevant(question: String, maxChars: Int = 700): List<Memory> {
        val words = words(question)
        var used = 0
        return all()
            .sortedWith(compareByDescending<Memory> { m -> words(m.text).count { it in words } }.thenByDescending { it.created })
            .takeWhile { used += it.text.length; used <= maxChars }
    }

    private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length > 2 }.toSet()

    private fun save(items: List<Memory>) = file.writeAtomically(gson.toJson(items))

    private companion object {
        const val MAX_LENGTH = 300
        const val MAX_ITEMS = 500
    }
}

/** Finds things worth remembering in a user message. Rules only: nothing is invented by the model. */
object MemoryExtractor {
    private val EXPLICIT = Regex("""(?is)^\s*(?:please\s+)?(?:remember|note|don't forget|do not forget)\s+(?:that\s+|this\s*:\s*)?(.{3,300})$""")
    private val PERSONAL = listOf(
        """my name is [^.!?\n]{2,60}""", """(?:please )?call me [^.!?\n]{2,40}""",
        """i(?:'m| am) from [^.!?\n]{2,60}""", """i live in [^.!?\n]{2,60}""",
        """i work (?:as|at|for|on) [^.!?\n]{2,80}""", """i(?:'m| am) (?:working on|learning|studying|building) [^.!?\n]{2,80}""",
        """i (?:really )?(?:like|love|prefer|hate) [^.!?\n]{2,80}""", """my (?:favou?rite [^.!?\n]{2,30}|birthday|job|hobby) is [^.!?\n]{2,60}""",
    ).map { Regex("(?i)\\b$it") }

    /** "Remember that ..." is a direct request and is saved without asking. */
    fun explicit(message: String): String? {
        if (message.trimEnd().endsWith("?")) return null
        return EXPLICIT.find(message)?.groupValues?.get(1)?.trim()?.trimEnd('.')
    }

    /** A possible fact that is only saved after the user approves it. */
    fun suggestion(message: String): String? {
        if (message.trimEnd().endsWith("?")) return null
        return PERSONAL.firstNotNullOfOrNull { it.find(message) }?.value?.trim()
    }
}

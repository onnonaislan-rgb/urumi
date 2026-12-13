package com.urumi.core.chat

import com.google.gson.Gson
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Write to a temporary file, then rename, so a crash never leaves half a file. */
fun File.writeAtomically(text: String) {
    parentFile?.mkdirs()
    val temp = File(parentFile, "$name.tmp")
    temp.writeText(text)
    Files.move(temp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

/** One JSON file per conversation in app-private storage. */
class ConversationStore(private val dir: File) {
    private val gson = Gson()

    @Synchronized
    fun list(): List<Conversation> =
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull(::read)
            .sortedByDescending { it.updated }

    @Synchronized
    fun save(conversation: Conversation) = file(conversation.id).writeAtomically(gson.toJson(conversation))

    @Synchronized
    fun delete(id: String) {
        file(id).delete()
    }

    @Synchronized
    fun clear() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    private fun file(id: String) = File(dir, "${id.filter { it.isLetterOrDigit() || it == '-' }}.json")

    private fun read(file: File): Conversation? =
        runCatching { gson.fromJson(file.readText(), Conversation::class.java) }.getOrNull()
}

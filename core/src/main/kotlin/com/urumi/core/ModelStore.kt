package com.urumi.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Files of one model inside the app's private model directory.
 *  <name>.gguf           the installed model
 *  <name>.gguf.part      an unfinished download
 *  <name>.gguf.verified  "sha256 size", written only after the checksum matched
 */
class ModelStore(private val dir: File, val spec: ModelSpec) {
    val modelFile = File(dir, spec.fileName)
    val partFile = File(dir, spec.fileName + ".part")
    private val marker = File(dir, spec.fileName + ".verified")

    fun ensureDir() {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create the model folder")
    }

    /** Cheap check used on every launch; the file is not hashed again. */
    fun isInstalled(): Boolean =
        modelFile.isFile && marker.isFile && marker.readText() == markerText(modelFile.length())

    /** Recovers a model that was moved into place but not marked (app killed between the two steps). */
    fun recoverUnmarked(): Boolean {
        if (isInstalled()) return true
        if (!modelFile.isFile) return false
        if (sha256(modelFile) != spec.sha256) return false
        marker.writeText(markerText(modelFile.length()))
        return true
    }

    /** Verifies the finished .part file and moves it into place. A bad file is deleted. */
    fun install() {
        if (sha256(partFile) != spec.sha256) {
            partFile.delete()
            throw IOException("Verification failed: the file did not match its checksum. It was deleted; download again.")
        }
        marker.delete()
        Files.move(
            partFile.toPath(), modelFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
        )
        marker.writeText(markerText(modelFile.length()))
    }

    fun partialBytes(): Long = if (partFile.isFile) partFile.length() else 0L

    fun installedBytes(): Long = if (modelFile.isFile) modelFile.length() else 0L

    fun discardPartial() {
        partFile.delete()
    }

    fun deleteAll() {
        marker.delete()
        modelFile.delete()
        partFile.delete()
        if (modelFile.exists() || partFile.exists()) throw IOException("Could not delete the model files")
    }

    private fun markerText(size: Long) = "${spec.sha256} $size"

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

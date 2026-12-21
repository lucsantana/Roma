// SPDX-License-Identifier: GPL-3.0-or-later
package com.bitchat.android.features.file

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Desktop port of the functions of Bitchat Android's FileUtils that the mesh engine calls when a file or
 * voice note arrives. The bodies are upstream's; the Android-only parts (content URIs, FileProvider, the
 * Downloads folder) are left out until desktop sends files.
 */
object FileUtils {

    private const val TAG = "FileUtils"

    /**
     * Save an incoming file to the app's cache, keeping the sender's name when it is safe and unique.
     */
    fun saveIncomingFile(
        context: Context,
        file: com.bitchat.android.model.BitchatFilePacket
    ): String {
        val lowerMime = file.mimeType.lowercase()
        val isImage = lowerMime.startsWith("image/")
        // FIX: Use cacheDir instead of filesDir to prevent storage exhaustion attacks (Issue #592)
        // Files in cacheDir are eligible for automatic system cleanup when space is low
        val baseDir = context.cacheDir
        val subdir = if (isImage) "images/incoming" else "files/incoming"
        val dir = java.io.File(baseDir, subdir).apply { mkdirs() }

        fun extFromMime(m: String): String = when (m.lowercase()) {
            "image/jpeg", "image/jpg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "application/pdf" -> ".pdf"
            "text/plain" -> ".txt"
            else -> if (isImage) ".jpg" else ".bin"
        }

        // Prefer transmitted original name; ensure uniqueness to avoid overwrites
        val baseName = (file.fileName.takeIf { it.isNotBlank() }
            ?: (if (isImage) "img" else "file"))
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val ext = extFromMime(lowerMime)
        var safeName = if (baseName.contains('.')) baseName else baseName + ext
        var idx = 1
        while (java.io.File(dir, safeName).exists() && idx < 1000) {
            val dot = safeName.lastIndexOf('.')
            safeName = if (dot > 0) {
                val b = safeName.substring(0, dot)
                val e = safeName.substring(dot)
                "$b ($idx)$e"
            } else {
                "$safeName ($idx)"
            }
            idx++
        }

        return try {
            val out = java.io.File(dir, safeName)
            out.outputStream().use { it.write(file.content) }
            out.absolutePath
        } catch (_: Exception) {
            // Fallback to cache dir with uniqueness
            try {
                var fallback = safeName
                var idx2 = 1
                while (java.io.File(context.cacheDir, fallback).exists() && idx2 < 1000) {
                    val dot = fallback.lastIndexOf('.')
                    fallback = if (dot > 0) {
                        val b = fallback.substring(0, dot)
                        val e = fallback.substring(dot)
                        "$b ($idx2)$e"
                    } else {
                        "$fallback ($idx2)"
                    }
                    idx2++
                }
                val out = java.io.File(context.cacheDir, fallback)
                out.outputStream().use { it.write(file.content) }
                out.absolutePath
            } catch (_: Exception) {
                val tmp = java.io.File.createTempFile(if (isImage) "img_" else "file_", if (isImage) ".jpg" else ".bin")
                tmp.writeBytes(file.content)
                tmp.absolutePath
            }
        }
    }

    /**
     * Classify BitchatMessageType from MIME string used in file messages.
     */
    fun messageTypeForMime(mime: String): com.bitchat.android.model.BitchatMessageType {
        val lower = mime.lowercase()
        return when {
            lower.startsWith("image/") -> com.bitchat.android.model.BitchatMessageType.Image
            lower.startsWith("audio/") -> com.bitchat.android.model.BitchatMessageType.Audio
            else -> com.bitchat.android.model.BitchatMessageType.File
        }
    }

    /**
     * Recursively delete all media files (incoming and outgoing)
     * Used for Panic Mode cleanup
     */
    fun clearAllMedia(context: Context) {
        try {
            // Clear files dir subdirectories (legacy storage and outgoing)
            val filesDir = context.filesDir
            val dirsToClear = listOf(
                "files/incoming",
                "files/outgoing",
                "images/incoming",
                "images/outgoing",
                "voicenotes"
            )

            dirsToClear.forEach { subDir ->
                val dir = File(filesDir, subDir)
                if (dir.exists()) {
                    dir.deleteRecursively()
                    Log.d(TAG, "Deleted media directory from filesDir: $subDir")
                }
            }
            
            // Clear cache dir subdirectories (new incoming storage)
            // Note: cacheDir.deleteRecursively() below would handle this, but being explicit ensures these
            // specific media folders are targeted even if full cache clear fails or is modified later.
            val cacheDir = context.cacheDir
            val cacheDirsToClear = listOf(
                "files/incoming",
                "images/incoming"
            )
            
            cacheDirsToClear.forEach { subDir ->
                val dir = File(cacheDir, subDir)
                if (dir.exists()) {
                    dir.deleteRecursively()
                    Log.d(TAG, "Deleted media directory from cacheDir: $subDir")
                }
            }
            
            // Also clear entire cache dir as a catch-all
            context.cacheDir.deleteRecursively()
            Log.d(TAG, "Cleared entire cache directory")

        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear media files", e)
        }
    }
}

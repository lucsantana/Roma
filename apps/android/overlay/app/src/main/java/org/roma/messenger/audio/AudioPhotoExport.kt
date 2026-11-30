// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AudioPhotoExport {
    suspend fun save(context: Context, pixels: IntArray) = withContext(Dispatchers.IO) {
        require(pixels.size == 320*240) { "Imagem inválida." }
        val resolver = context.contentResolver
        val name = "ROMA-SSTV-${System.currentTimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ROMA")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Não foi possível criar a imagem em Fotos.")
        try {
            val bitmap = Bitmap.createBitmap(pixels, 320, 240, Bitmap.Config.ARGB_8888)
            try {
                val stream = resolver.openOutputStream(uri) ?: error("Não foi possível gravar em Fotos.")
                stream.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Falha ao salvar a imagem." } }
            } finally { bitmap.recycle() }
            if (Build.VERSION.SDK_INT >= 29) check(resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) == 1) { "Não foi possível concluir a gravação em Fotos." }
        } catch (e: Exception) { runCatching { resolver.delete(uri, null, null) }; throw e }
    }
}

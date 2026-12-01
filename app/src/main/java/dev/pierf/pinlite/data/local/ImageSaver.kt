package dev.pierf.pinlite.data.local

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

class ImageSaver(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
) {
    suspend fun saveToGallery(imageUrl: String, pinId: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(imageUrl).get().build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("Download fallito (HTTP ${response.code})"))
                }
                val body = response.body ?: return@withContext Result.failure(IOException("Corpo risposta vuoto"))
                val mimeType = response.header("Content-Type")
                    ?.substringBefore(';')
                    ?.trim()
                    ?.takeIf { it.startsWith("image/") }
                    ?: guessMimeType(imageUrl)
                val ext = when (mimeType) {
                    "image/png" -> "png"
                    "image/webp" -> "webp"
                    else -> "jpg"
                }
                val fileName = "pinlite_${pinId}_${System.currentTimeMillis()}.$ext"

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver = context.contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PinLite")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: return@withContext Result.failure(IOException("Impossibile creare file in MediaStore"))

                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            body.byteStream().copyTo(out)
                        } ?: return@withContext Result.failure(IOException("Impossibile aprire stream MediaStore"))

                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        Result.success("Pictures/PinLite/$fileName")
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        Result.failure(e)
                    }
                } else {
                    val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
                    val targetDir = File(baseDir, "PinLite").apply { mkdirs() }
                    val targetFile = File(targetDir, fileName)
                    targetFile.outputStream().use { out ->
                        body.byteStream().copyTo(out)
                    }
                    Result.success(targetFile.absolutePath)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun guessMimeType(url: String): String {
        val lower = url.substringBefore('?').lowercase()
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            else -> "image/jpeg"
        }
    }
}

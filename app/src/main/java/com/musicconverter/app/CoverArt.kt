package com.musicconverter.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Cover art helper: matched online covers, YouTube thumbnails (cropped square),
 * user-picked images, previews for the UI, and JPEG bytes for embedding into the MP3.
 *
 * Note: deliberately uses if/else instead of `when` on CoverMode, so adding a mode
 * can never cause a "when must be exhaustive" build error here.
 */
object CoverArt {

    private const val PREVIEW_SIZE = 240
    private const val EMBED_SIZE = 600

    private val cache = LruCache<String, Bitmap>(120)

    /** Small bitmap for showing in the app. Null = no cover / not available. */
    suspend fun preview(song: Song): Bitmap? = withContext(Dispatchers.IO) {
        val mode = song.coverMode
        if (mode == CoverMode.NONE) {
            null
        } else if (mode == CoverMode.CUSTOM) {
            val path = song.coverPath
            if (path == null) {
                null
            } else {
                val key = "file:$path"
                cache.get(key) ?: BitmapFactory.decodeFile(path)?.also { cache.put(key, it) }
            }
        } else if (mode == CoverMode.ONLINE && song.coverUrl != null) {
            val small = smallerUrl(song.coverUrl)
            val key = "url:$small"
            cache.get(key)
                ?: fetchUrlSquare(small, PREVIEW_SIZE)?.also { cache.put(key, it) }
                ?: youtubePreview(song)
        } else {
            youtubePreview(song)
        }
    }

    /** JPEG bytes to embed in the MP3, or null for "no cover" / if nothing can be fetched. */
    suspend fun coverBytes(song: Song): ByteArray? = withContext(Dispatchers.IO) {
        val mode = song.coverMode
        if (mode == CoverMode.NONE) {
            null
        } else if (mode == CoverMode.CUSTOM) {
            val path = song.coverPath
            if (path == null) null else runCatching { File(path).readBytes() }.getOrNull()
        } else {
            val online = if (mode == CoverMode.ONLINE && song.coverUrl != null) {
                fetchUrlSquare(song.coverUrl, EMBED_SIZE)
            } else {
                null
            }
            val bitmap = online ?: fetchYoutubeSquare(song.videoId, EMBED_SIZE, true)
            if (bitmap == null) null else toJpeg(bitmap)
        }
    }

    /**
     * Copies an image picked from the gallery into the app (square-cropped, max 600px).
     * Returns the saved file's path, or null if the image could not be read.
     */
    suspend fun importCustom(context: Context, uri: Uri, songId: String): String? =
        withContext(Dispatchers.IO) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext null

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / sample > 2000) sample *= 2

                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    ?: return@withContext null

                val jpeg = toJpeg(scaleDown(squareCrop(bitmap), EMBED_SIZE))
                val file = File(Storage.coversDir(context), "$songId-${System.currentTimeMillis()}.jpg")
                file.writeBytes(jpeg)
                file.absolutePath
            } catch (e: Exception) {
                null
            }
        }

    // ---- internals ---------------------------------------------------------

    private fun youtubePreview(song: Song): Bitmap? {
        val key = "yt:${song.videoId}"
        return cache.get(key)
            ?: fetchYoutubeSquare(song.videoId, PREVIEW_SIZE, false)?.also { cache.put(key, it) }
    }

    /** Deezer / iTunes cover URLs contain their size; ask for a smaller one for list thumbnails. */
    private fun smallerUrl(url: String): String =
        url.replace("1000x1000", "250x250").replace("600x600bb", "200x200bb")

    private fun fetchUrlSquare(url: String, size: Int): Bitmap? {
        val bytes = Http.bytes(url) ?: return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return scaleDown(squareCrop(bitmap), size)
    }

    private fun fetchYoutubeSquare(videoId: String, size: Int, tryMaxRes: Boolean): Bitmap? {
        val urls = ArrayList<String>()
        if (tryMaxRes) urls.add("https://i.ytimg.com/vi/$videoId/maxresdefault.jpg")
        urls.add("https://i.ytimg.com/vi/$videoId/hqdefault.jpg")

        for (url in urls) {
            val bitmap = fetchUrlSquare(url, size)
            if (bitmap != null) return bitmap
        }
        return null
    }

    /** Centre square crop. YouTube's 4:3 thumbnails have black bars baked in; drop those first. */
    private fun squareCrop(source: Bitmap): Bitmap {
        var bitmap = source
        val ratio = bitmap.width.toFloat() / bitmap.height.toFloat()
        if (abs(ratio - 4f / 3f) < 0.02f) {
            val height = (bitmap.width * 9f / 16f).toInt()
            val top = (bitmap.height - height) / 2
            bitmap = Bitmap.createBitmap(bitmap, 0, top, bitmap.width, height)
        }
        val side = min(bitmap.width, bitmap.height)
        val left = (bitmap.width - side) / 2
        val top = (bitmap.height - side) / 2
        return Bitmap.createBitmap(bitmap, left, top, side, side)
    }

    private fun scaleDown(square: Bitmap, limit: Int): Bitmap =
        if (square.width <= limit) square else Bitmap.createScaledBitmap(square, limit, limit, true)

    private fun toJpeg(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return out.toByteArray()
    }
}

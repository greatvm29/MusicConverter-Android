package com.musicconverter.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Replaces playlist.csv / processed.csv from the desktop app.
 * Files live in the app's private storage.
 */
object Storage {

    private fun playlistFile(context: Context) = File(context.filesDir, "playlist.json")
    private fun processedFile(context: Context) = File(context.filesDir, "processed.jsonl")

    /** Scratch folder for in-progress downloads (cleared before every conversion run). */
    fun workDir(context: Context): File =
        File(context.cacheDir, "downloads").apply { mkdirs() }

    fun clearWorkDir(context: Context) {
        workDir(context).listFiles()?.forEach { it.delete() }
    }

    /** Folder holding cover images the user picked from the gallery. */
    fun coversDir(context: Context): File =
        File(context.filesDir, "covers").apply { mkdirs() }

    fun clearCovers(context: Context) {
        coversDir(context).listFiles()?.forEach { it.delete() }
    }

    // ---- playlist (was playlist.csv) -------------------------------------

    fun savePlaylist(context: Context, songs: List<Song>) {
        val array = JSONArray()
        songs.forEach { song ->
            array.put(
                JSONObject()
                    .put("title", song.title)
                    .put("artist", song.artist)
                    .put("url", song.url)
                    .put("album", song.album)
                    .put("genre", song.genre)
                    .put("coverMode", song.coverMode.name)
                    .put("coverPath", song.coverPath ?: JSONObject.NULL)
                    .put("coverUrl", song.coverUrl ?: JSONObject.NULL)
                    .put("verified", song.verified)
                    .put("durationSec", song.durationSec)
            )
        }
        playlistFile(context).writeText(array.toString(), Charsets.UTF_8)
    }

    fun loadPlaylist(context: Context): List<Song> {
        val file = playlistFile(context)
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val url = obj.optString("url")
                if (url.isBlank()) {
                    null
                } else {
                    val mode = runCatching {
                        CoverMode.valueOf(obj.optString("coverMode", "YOUTUBE"))
                    }.getOrDefault(CoverMode.YOUTUBE)
                    val path = if (obj.isNull("coverPath")) null
                    else obj.optString("coverPath").takeIf { it.isNotBlank() }
                    val coverUrl = if (obj.isNull("coverUrl")) null
                    else obj.optString("coverUrl").takeIf { it.isNotBlank() }
                    Song(
                        title = obj.optString("title", "Unknown"),
                        artist = obj.optString("artist", "Unknown"),
                        url = url,
                        album = obj.optString("album", ""),
                        coverMode = mode,
                        coverPath = path,
                        coverUrl = coverUrl,
                        verified = obj.optBoolean("verified", false),
                        durationSec = obj.optInt("durationSec", 0),
                        genre = obj.optString("genre", "")
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun clearPlaylist(context: Context) {
        playlistFile(context).delete()
    }

    // ---- processed history (was processed.csv) ----------------------------

    fun loadProcessed(context: Context): Set<String> {
        val file = processedFile(context)
        if (!file.exists()) return emptySet()
        val urls = HashSet<String>()
        file.forEachLine(Charsets.UTF_8) { line ->
            if (line.isNotBlank()) {
                try {
                    val url = JSONObject(line).optString("url")
                    if (url.isNotBlank()) urls.add(url)
                } catch (e: Exception) {
                    // ignore a corrupt line
                }
            }
        }
        return urls
    }

    fun markProcessed(context: Context, song: Song) {
        val line = JSONObject()
            .put("title", song.title)
            .put("artist", song.artist)
            .put("url", song.url)
            .toString()
        processedFile(context).appendText(line + "\n", Charsets.UTF_8)
    }

    /** Forget that these songs were converted, so the next run converts them again. */
    fun unmarkProcessed(context: Context, urls: Set<String>) {
        val file = processedFile(context)
        if (!file.exists() || urls.isEmpty()) return
        val kept = file.readLines(Charsets.UTF_8).filter { line ->
            if (line.isBlank()) {
                false
            } else {
                val url = try {
                    JSONObject(line).optString("url")
                } catch (e: Exception) {
                    ""
                }
                url !in urls
            }
        }
        file.writeText(
            if (kept.isEmpty()) "" else kept.joinToString("\n") + "\n",
            Charsets.UTF_8
        )
    }

    fun clearProcessed(context: Context) {
        processedFile(context).delete()
    }
}

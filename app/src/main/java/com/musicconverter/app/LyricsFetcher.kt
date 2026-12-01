package com.musicconverter.app

import android.util.Log
import com.musicconverter.app.core.LyricsChooser
import com.musicconverter.app.core.TextMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Looks up lyrics on LRCLIB (free, no account) and decides - using the real length of the MP3 -
 * whether the timestamps can be trusted. The decision logic is core/LyricsChooser.java (unit tested).
 */
object LyricsFetcher {

    private const val TAG = "LyricsFetcher"
    private const val BASE = "https://lrclib.net/api"

    /** [text] goes into the MP3's lyrics tag: LRC text if [synced], otherwise plain lyrics. */
    class Result(val text: String, val synced: Boolean)

    suspend fun fetch(song: Song, audioSeconds: Double): Result? = withContext(Dispatchers.IO) {
        val title = TextMatch.withoutFeat(song.title)
        val artist = if (song.artist.equals("Unknown", ignoreCase = true)) ""
        else TextMatch.withoutFeat(song.artist)
        if (title.isBlank()) return@withContext null

        val records = ArrayList<LyricsChooser.Record>()

        // 1) exact lookup (needs artist + a known length)
        if (artist.isNotEmpty() && audioSeconds > 0) {
            val url = "$BASE/get?artist_name=${enc(artist)}&track_name=${enc(title)}" +
                (if (song.album.isNotBlank()) "&album_name=${enc(song.album)}" else "") +
                "&duration=${audioSeconds.toInt()}"
            val body = textOrNull(url)
            if (body != null) {
                val record = try {
                    parseRecord(JSONObject(body))
                } catch (e: Exception) {
                    null
                }
                if (record != null) records.add(record)
            }
        }

        var choice = LyricsChooser.pick(title, artist, audioSeconds, records)

        // 2) fuzzy search, if nothing was found or we only have unsynced lyrics so far
        if (choice == null || !choice.synced) {
            val url = if (artist.isNotEmpty()) {
                "$BASE/search?track_name=${enc(title)}&artist_name=${enc(artist)}"
            } else {
                "$BASE/search?q=${enc(title)}"
            }
            val body = textOrNull(url)
            if (body != null) {
                try {
                    val array = JSONArray(body)
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val record = parseRecord(obj)
                        if (record != null) records.add(record)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read LRCLIB search result", e)
                }
            }
            choice = LyricsChooser.pick(title, artist, audioSeconds, records)
        }

        if (choice == null) null else Result(choice.text, choice.synced)
    }

    private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")

    private fun textOrNull(url: String): String? {
        val result = Http.get(url) ?: return null
        return if (result.code == 200) result.body.toString(Charsets.UTF_8) else null
    }

    private fun parseRecord(obj: JSONObject): LyricsChooser.Record? {
        val record = LyricsChooser.Record()
        record.track = str(obj, "trackName")
        record.artist = str(obj, "artistName")
        record.album = str(obj, "albumName")
        record.durationSeconds = if (obj.isNull("duration")) 0.0 else obj.optDouble("duration", 0.0)
        record.plain = str(obj, "plainLyrics")
        record.synced = str(obj, "syncedLyrics")
        record.instrumental = obj.optBoolean("instrumental", false)
        return if (record.track.isEmpty()) null else record
    }

    /** JSON null / missing -> "" (org.json would otherwise return the text "null"). */
    private fun str(obj: JSONObject, key: String): String =
        if (obj.isNull(key)) "" else obj.optString(key)
}

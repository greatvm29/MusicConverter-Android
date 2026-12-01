package com.musicconverter.app

import com.musicconverter.app.core.Id3Writer
import com.musicconverter.app.core.Mp3Info
import java.io.File
import java.io.IOException

/**
 * Thin wrapper around the tested Java core (core/Id3Writer.java, core/Mp3Info.java).
 * Writes ID3v2.3 tags (UTF-16) because that is what Poweramp and most players read best.
 */
object Id3Tagger {

    class TagData(
        val title: String,
        val artist: String,
        val album: String,
        val genre: String,
        /** Plain lyrics, or LRC text ("[mm:ss.xx]line") for synchronized lyrics. Empty = none. */
        val lyrics: String,
        val coverJpeg: ByteArray?
    )

    /** Real playing length of the MP3 in seconds, or 0.0 if unknown. */
    fun durationSeconds(file: File): Double =
        try {
            Mp3Info.durationSeconds(file.readBytes())
        } catch (e: Exception) {
            0.0
        }

    fun write(file: File, data: TagData) {
        val tags = Id3Writer.Tags()
        tags.title = data.title
        tags.artist = data.artist
        tags.albumArtist = data.artist // lets Poweramp group an album under one artist
        tags.album = data.album
        tags.genre = data.genre
        tags.lyrics = data.lyrics
        tags.coverJpeg = data.coverJpeg

        val tagged = Id3Writer.retag(file.readBytes(), tags)
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeBytes(tagged)
        if (!file.delete() || !temp.renameTo(file)) {
            throw IOException("Could not replace ${file.name} with the tagged copy")
        }
    }
}

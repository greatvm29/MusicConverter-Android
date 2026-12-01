package com.musicconverter.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.musicconverter.app.core.FileNames
import java.io.File

/**
 * Saves finished MP3s into the public Music folder (Music/MusicConverter) using
 * MediaStore, so they show up in any music player and in the Files app without
 * needing storage permissions.
 */
object MusicLibrary {

    const val FOLDER_NAME = "MusicConverter"
    private val RELATIVE_PATH = "${Environment.DIRECTORY_MUSIC}/$FOLDER_NAME"

    /** "Artist - Title.mp3" (or just "Title.mp3" when the artist is unknown). */
    fun fileName(song: Song): String = FileNames.fileName(song.title, song.artist)

    /** Copies [source] into Music/MusicConverter (overwriting a same-named file) and deletes [source]. */
    fun save(context: Context, source: File, song: Song): Uri {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val displayName = fileName(song)
        val hasArtist = !song.artist.equals("Unknown", ignoreCase = true) && song.artist.isNotBlank()

        val existing = findExisting(context, collection, displayName)

        val uri: Uri = existing ?: run {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                put(MediaStore.Audio.Media.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.Audio.Media.TITLE, song.title)
                if (hasArtist) put(MediaStore.Audio.Media.ARTIST, song.artist)
                if (song.album.isNotBlank()) put(MediaStore.Audio.Media.ALBUM, song.album)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            resolver.insert(collection, values)
                ?: throw IllegalStateException("Could not create $displayName in Music library")
        }

        try {
            resolver.openOutputStream(uri, "wt")?.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            } ?: throw IllegalStateException("Could not open $displayName for writing")

            if (existing == null) {
                val done = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            } else {
                // Best effort: refresh the library's copy of the tags for an overwritten file.
                try {
                    val refreshed = ContentValues().apply {
                        put(MediaStore.Audio.Media.TITLE, song.title)
                        if (hasArtist) put(MediaStore.Audio.Media.ARTIST, song.artist)
                        if (song.album.isNotBlank()) put(MediaStore.Audio.Media.ALBUM, song.album)
                    }
                    resolver.update(uri, refreshed, null, null)
                } catch (e: Exception) {
                    // not important
                }
            }
        } catch (e: Exception) {
            if (existing == null) resolver.delete(uri, null, null)
            throw e
        }

        source.delete()
        return uri
    }

    private fun findExisting(context: Context, collection: Uri, displayName: String): Uri? {
        val projection = arrayOf(MediaStore.Audio.Media._ID)
        val selection =
            "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(displayName, "$RELATIVE_PATH%")

        context.contentResolver.query(collection, projection, selection, args, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                return ContentUris.withAppendedId(collection, cursor.getLong(0))
            }
        }
        return null
    }
}

package com.musicconverter.app

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Application-wide state + orchestration. This is the Android equivalent of
 * ui.py's worker threads and converter.py's process_playlist().
 *
 * It lives outside any Activity so a conversion keeps running (inside
 * ConversionService) when the screen is off or the app is in the background.
 */
object Converter {

    private const val TAG = "Converter"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var job: Job? = null
    @Volatile private var currentProcessId: String? = null
    private var initialized = false

    /** What happened when tags/lyrics/cover were embedded into one MP3. */
    private class Embedded(val note: String, val syncedLyrics: Boolean, val plainLyrics: Boolean)

    // ---------------------------------------------------------------------
    // Startup
    // ---------------------------------------------------------------------

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext

        scope.launch {
            val saved = Storage.loadPlaylist(app)
            if (saved.isNotEmpty()) {
                _state.update { s ->
                    s.copy(
                        songs = saved.map { SongItem(it) },
                        progressLabel = "${saved.size} songs loaded.",
                        statusText = "Playlist ready."
                    )
                }
            }
            // Warm up yt-dlp/ffmpeg so the first extraction is quick.
            try {
                Engine.ensureReady(app)
            } catch (e: Exception) {
                Log.e(TAG, "Engine init failed", e)
            }
        }
    }

    // ---------------------------------------------------------------------
    // Playlist extraction + metadata matching   (ui.py: extract / extract_worker)
    // ---------------------------------------------------------------------

    fun extract(context: Context, rawUrl: String) {
        if (_state.value.busy) return
        val app = context.applicationContext
        val url = rawUrl.trim()

        if (url.isEmpty()) {
            showDialog("Missing URL", "Please enter a YouTube playlist URL.")
            return
        }

        _state.update { s ->
            s.copy(
                phase = Phase.EXTRACTING,
                songs = emptyList(),
                doneCount = 0,
                currentIndex = 0,
                currentSongProgress = 0f,
                summary = null,
                statusText = "Extracting playlist...",
                statusIsError = false,
                progressLabel = "Connecting to YouTube..."
            )
        }

        job = scope.launch {
            val processId = "extract"
            currentProcessId = processId
            try {
                Engine.ensureReady(app)
                val songs = Engine.extractPlaylist(url, processId)
                currentProcessId = null

                if (songs.isEmpty()) {
                    _state.update { s ->
                        s.copy(
                            phase = Phase.IDLE,
                            statusText = "No songs found.",
                            progressLabel = "Waiting for playlist...",
                            dialog = DialogInfo("Empty Playlist", "No songs could be extracted.")
                        )
                    }
                } else {
                    Storage.savePlaylist(app, songs)
                    _state.update { s ->
                        s.copy(
                            songs = songs.map { SongItem(it) },
                            phase = Phase.MATCHING,
                            doneCount = 0,
                            matchTotal = songs.size,
                            statusText = "Looking up accurate artist names, genres and cover art...",
                            statusIsError = false,
                            progressLabel = "Matching artist names and cover art..."
                        )
                    }
                    runMatching(app, songs.indices.toList(), unmarkChanged = false)
                }
            } catch (e: CancellationException) {
                finishCancelled(app)
            } catch (e: Exception) {
                Log.e(TAG, "Extraction failed", e)
                fail(e)
            } finally {
                currentProcessId = null
            }
        }
    }

    /** Retries the online lookup for songs still marked Unverified. */
    fun matchUnverified(context: Context) {
        if (_state.value.busy) return
        val app = context.applicationContext
        val indices = _state.value.songs.mapIndexedNotNull { i, item ->
            if (item.song.verified) null else i
        }
        if (indices.isEmpty()) return

        _state.update { s ->
            s.copy(
                phase = Phase.MATCHING,
                doneCount = 0,
                matchTotal = indices.size,
                summary = null,
                statusText = "Looking up accurate artist names, genres and cover art...",
                statusIsError = false,
                progressLabel = "Matching artist names and cover art..."
            )
        }
        job = scope.launch {
            try {
                runMatching(app, indices, unmarkChanged = true)
            } catch (e: CancellationException) {
                finishCancelled(app)
            } catch (e: Exception) {
                Log.e(TAG, "Matching failed", e)
                fail(e)
            }
        }
    }

    private suspend fun runMatching(app: Context, indices: List<Int>, unmarkChanged: Boolean) {
        val total = indices.size
        var matched = 0
        val changedUrls = HashSet<String>()

        for ((n, index) in indices.withIndex()) {
            coroutineContext.ensureActive()
            val current = _state.value.songs.getOrNull(index)?.song ?: continue

            _state.update { s ->
                s.copy(
                    doneCount = n,
                    progressLabel = "Matching ${n + 1}/$total: ${current.title}"
                )
            }

            val found = try {
                Metadata.match(current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Match failed for ${current.title}", e)
                null
            }

            if (found != null) {
                matched++
                val metadataChanged = found.copy(verified = current.verified) != current
                if (metadataChanged) changedUrls.add(current.url)

                _state.update { s ->
                    val list = s.songs.toMutableList()
                    if (index in list.indices) {
                        val resetStatus = unmarkChanged && metadataChanged
                        list[index] = list[index].copy(
                            song = found,
                            status = if (resetStatus) SongStatus.PENDING else list[index].status,
                            error = if (resetStatus) null else list[index].error
                        )
                    }
                    s.copy(songs = list)
                }
            }
            delay(120)
        }

        Storage.savePlaylist(app, _state.value.songs.map { item -> item.song })
        if (unmarkChanged && changedUrls.isNotEmpty()) {
            Storage.unmarkProcessed(app, changedUrls)
        }

        _state.update { s ->
            s.copy(
                phase = Phase.IDLE,
                doneCount = 0,
                matchTotal = 0,
                progressLabel = "${s.songs.size} songs ready - $matched of $total matched online.",
                statusText = if (matched < total) {
                    "Songs marked Unverified: tap one to check or edit it."
                } else {
                    "Playlist ready. Tap any song to edit it."
                },
                statusIsError = false
            )
        }
    }

    private fun finishCancelled(app: Context) {
        val songs = _state.value.songs.map { item -> item.song }
        if (songs.isNotEmpty()) Storage.savePlaylist(app, songs)
        _state.update { s ->
            s.copy(
                phase = Phase.IDLE,
                doneCount = 0,
                matchTotal = 0,
                statusText = "Stopped. Songs not matched are marked Unverified.",
                progressLabel = if (s.songs.isEmpty()) "Waiting for playlist..." else "${s.songs.size} songs loaded."
            )
        }
    }

    // ---------------------------------------------------------------------
    // Editing songs (title / artist / album / genre / cover art)
    // ---------------------------------------------------------------------

    /**
     * Saves edits to one song and marks it as checked. If the metadata changed, the song goes
     * back to Pending and is forgotten from the "already converted" list, so the next run
     * converts it again.
     */
    fun updateSong(context: Context, index: Int, updated: Song) {
        if (_state.value.busy) return
        val app = context.applicationContext
        val old = _state.value.songs.getOrNull(index)?.song ?: return

        val reviewed = updated.copy(verified = true)
        val metadataChanged = old.copy(verified = true) != reviewed
        if (!metadataChanged && old.verified) return

        _state.update { s ->
            val list = s.songs.toMutableList()
            if (index in list.indices) {
                list[index] = if (metadataChanged) {
                    list[index].copy(song = reviewed, status = SongStatus.PENDING, error = null, note = null)
                } else {
                    list[index].copy(song = reviewed)
                }
            }
            s.copy(songs = list)
        }
        scope.launch {
            if (metadataChanged) Storage.unmarkProcessed(app, setOf(reviewed.url))
            Storage.savePlaylist(app, _state.value.songs.map { item -> item.song })
        }
    }

    /**
     * Applies the given values to every song. Null / blank values are left alone.
     * Pass coverMode (+ coverPath for CUSTOM) to change all covers. ONLINE only applies to
     * songs that have a matched cover.
     */
    fun applyToAll(
        context: Context,
        artist: String? = null,
        album: String? = null,
        genre: String? = null,
        coverMode: CoverMode? = null,
        coverPath: String? = null
    ) {
        if (_state.value.busy) return
        val app = context.applicationContext
        val current = _state.value.songs

        val updatedSongs = current.map { item ->
            var song = item.song
            if (!artist.isNullOrBlank()) song = song.copy(artist = artist.trim(), verified = true)
            if (!album.isNullOrBlank()) song = song.copy(album = album.trim())
            if (!genre.isNullOrBlank()) song = song.copy(genre = genre.trim())
            if (coverMode != null) {
                if (coverMode == CoverMode.ONLINE) {
                    if (song.coverUrl != null) song = song.copy(coverMode = CoverMode.ONLINE, coverPath = null)
                } else {
                    song = song.copy(
                        coverMode = coverMode,
                        coverPath = if (coverMode == CoverMode.CUSTOM) coverPath else null
                    )
                }
            }
            song
        }

        val changedUrls = current.indices
            .filter { i -> current[i].song != updatedSongs[i] }
            .map { i -> current[i].song.url }
            .toSet()
        if (changedUrls.isEmpty()) return

        _state.update { s ->
            s.copy(
                songs = s.songs.mapIndexed { i, item ->
                    val newSong = updatedSongs.getOrNull(i)
                    if (newSong != null && newSong != item.song) {
                        item.copy(song = newSong, status = SongStatus.PENDING, error = null, note = null)
                    } else {
                        item
                    }
                }
            )
        }
        scope.launch {
            Storage.unmarkProcessed(app, changedUrls)
            Storage.savePlaylist(app, _state.value.songs.map { item -> item.song })
        }
    }

    // ---------------------------------------------------------------------
    // Conversion   (ui.py: convert / convert_worker, converter.py: process_playlist)
    // ---------------------------------------------------------------------

    /**
     * Starts converting. Sets the CONVERTING phase synchronously so callers
     * (the foreground service) can immediately observe it.
     */
    fun convert(context: Context) {
        val current = _state.value
        if (current.busy || current.songs.isEmpty()) return
        val app = context.applicationContext
        val songs = current.songs.map { it.song }

        _state.update { s ->
            s.copy(
                phase = Phase.CONVERTING,
                songs = s.songs.map { item -> item.copy(status = SongStatus.PENDING, error = null, note = null) },
                doneCount = 0,
                currentIndex = 0,
                currentSongProgress = 0f,
                summary = null,
                statusText = "Converting...",
                statusIsError = false,
                progressLabel = "Starting conversion..."
            )
        }

        job = scope.launch { runConversion(app, songs) }
    }

    /**
     * Writes title / artist / album artist / album / genre / lyrics / cover art into the MP3.
     * Lyrics come from LRCLIB; they are embedded as timed (LRC) text only when the MP3's real
     * length matches the lyrics' track, otherwise as plain text. A failure here never loses
     * the song - it is saved untagged instead.
     */
    private suspend fun embedTags(mp3: File, song: Song): Embedded {
        return try {
            val seconds = Id3Tagger.durationSeconds(mp3)

            val lyrics = try {
                LyricsFetcher.fetch(song, seconds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Lyrics lookup failed for ${song.title}", e)
                null
            }

            val cover = try {
                CoverArt.coverBytes(song)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cover lookup failed for ${song.title}", e)
                null
            }

            val artist = if (song.artist.equals("Unknown", ignoreCase = true)) "" else song.artist
            Id3Tagger.write(
                mp3,
                Id3Tagger.TagData(
                    title = song.title,
                    artist = artist,
                    album = song.album,
                    genre = song.genre,
                    lyrics = lyrics?.text.orEmpty(),
                    coverJpeg = cover
                )
            )

            if (lyrics == null) {
                Embedded("No lyrics found", false, false)
            } else if (lyrics.synced) {
                Embedded("Synced lyrics", true, false)
            } else {
                Embedded("Plain lyrics", false, true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Tagging failed for ${song.title}; saving without tags", e)
            Embedded("Saved without tags", false, false)
        }
    }

    private suspend fun runConversion(app: Context, songs: List<Song>) {
        var completed = 0
        var failed = 0
        var skipped = 0
        var synced = 0
        var plain = 0
        var cancelled = false
        var fatal: Exception? = null
        val total = songs.size

        try {
            Engine.ensureReady(app)
            Storage.clearWorkDir(app)
            val processed = Storage.loadProcessed(app).toMutableSet()

            for ((i, song) in songs.withIndex()) {
                coroutineContext.ensureActive()
                val index = i + 1

                if (song.url in processed) {
                    skipped++
                    setStatus(i, SongStatus.SKIPPED, done = index)
                    continue
                }

                _state.update { s ->
                    s.copy(
                        currentIndex = index,
                        currentSongProgress = 0f,
                        progressLabel = "[$index/$total] Converting: ${song.title}"
                    )
                }
                setStatus(i, SongStatus.CONVERTING)

                try {
                    val processId = "convert-$index"
                    currentProcessId = processId

                    val mp3 = Engine.downloadMp3(app, song, processId) { percent ->
                        _state.update { s -> s.copy(currentSongProgress = percent) }
                    }

                    _state.update { s -> s.copy(progressLabel = "[$index/$total] Adding tags and lyrics: ${song.title}") }
                    val embedded = embedTags(mp3, song)
                    if (embedded.syncedLyrics) synced++
                    if (embedded.plainLyrics) plain++

                    MusicLibrary.save(app, mp3, song)

                    Storage.markProcessed(app, song)
                    processed.add(song.url)
                    completed++
                    setStatus(i, SongStatus.COMPLETED, done = index, note = embedded.note)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Killing the yt-dlp process on Stop surfaces as an exception here.
                    coroutineContext.ensureActive()
                    Log.e(TAG, "Failed: ${song.title} (${song.url})", e)
                    failed++
                    setStatus(i, SongStatus.FAILED, done = index, error = Engine.summarizeError(e))
                } finally {
                    currentProcessId = null
                }

                delay(1000)
            }
        } catch (e: CancellationException) {
            cancelled = true
        } catch (e: Exception) {
            Log.e(TAG, "Conversion aborted", e)
            fatal = e
        }

        val error = fatal
        _state.update { s ->
            s.copy(
                phase = Phase.IDLE,
                songs = s.songs.map { item ->
                    if (item.status == SongStatus.CONVERTING) item.copy(status = SongStatus.PENDING) else item
                },
                currentSongProgress = 0f,
                doneCount = if (!cancelled && error == null) total else s.doneCount,
                progressLabel = if (error != null) {
                    "Conversion could not start."
                } else if (cancelled) {
                    "Stopped."
                } else {
                    "Conversion finished!"
                },
                statusText = if (error != null) {
                    "An error occurred."
                } else if (cancelled) {
                    "Stopped. Run again to resume - finished songs are skipped."
                } else {
                    "All tasks completed."
                },
                statusIsError = error != null,
                summary = if (error == null) {
                    Summary(total, completed, failed, skipped, cancelled, synced, plain)
                } else {
                    null
                },
                dialog = if (error != null) DialogInfo("Error", error.message ?: error.toString()) else s.dialog
            )
        }
    }

    fun cancel() {
        job?.cancel()
        currentProcessId?.let { Engine.cancelProcess(it) }
    }

    // ---------------------------------------------------------------------
    // Misc actions
    // ---------------------------------------------------------------------

    fun updateEngine(context: Context) {
        if (_state.value.busy) return
        val app = context.applicationContext
        _state.update { s ->
            s.copy(phase = Phase.UPDATING, statusText = "Updating yt-dlp...", statusIsError = false)
        }
        job = scope.launch {
            try {
                val result = Engine.updateNow(app)
                _state.update { s ->
                    s.copy(
                        phase = Phase.IDLE,
                        statusText = "Ready",
                        dialog = DialogInfo("Update yt-dlp", result)
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Update failed", e)
                fail(e)
            }
        }
    }

    /** ui.py: clear() - clears the screen and the saved playlist, keeps conversion history. */
    fun clear(context: Context) {
        if (_state.value.busy) return
        val app = context.applicationContext
        _state.update { s ->
            s.copy(
                songs = emptyList(),
                doneCount = 0,
                currentIndex = 0,
                currentSongProgress = 0f,
                summary = null,
                progressLabel = "Waiting for playlist...",
                statusText = "Ready",
                statusIsError = false
            )
        }
        scope.launch {
            Storage.clearPlaylist(app)
            Storage.clearCovers(app)
        }
    }

    /** reset.py: forget the saved playlist and which songs were already converted. */
    fun resetHistory(context: Context) {
        if (_state.value.busy) return
        val app = context.applicationContext
        Storage.clearPlaylist(app)
        Storage.clearProcessed(app)
        Storage.clearCovers(app)
        _state.update { s ->
            s.copy(
                songs = emptyList(),
                doneCount = 0,
                summary = null,
                progressLabel = "Waiting for playlist...",
                statusText = "Ready",
                statusIsError = false,
                dialog = DialogInfo(
                    "History cleared",
                    "The saved playlist and the list of converted songs were reset. " +
                        "MP3 files already in Music/${MusicLibrary.FOLDER_NAME} were not touched."
                )
            )
        }
    }

    fun dismissDialog() = _state.update { s -> s.copy(dialog = null) }
    fun dismissSummary() = _state.update { s -> s.copy(summary = null) }

    private fun showDialog(title: String, message: String) =
        _state.update { s -> s.copy(dialog = DialogInfo(title, message)) }

    private fun fail(e: Exception) =
        _state.update { s ->
            s.copy(
                phase = Phase.IDLE,
                doneCount = 0,
                matchTotal = 0,
                statusText = "An error occurred.",
                statusIsError = true,
                progressLabel = if (s.songs.isEmpty()) "Waiting for playlist..." else "${s.songs.size} songs loaded.",
                dialog = DialogInfo("Error", e.message ?: e.toString())
            )
        }

    private fun setStatus(
        index: Int,
        status: SongStatus,
        done: Int? = null,
        error: String? = null,
        note: String? = null
    ) =
        _state.update { s ->
            val list = s.songs.toMutableList()
            if (index in list.indices) list[index] = list[index].copy(status = status, error = error, note = note)
            s.copy(songs = list, doneCount = done ?: s.doneCount)
        }
}

package com.musicconverter.app

enum class CoverMode { YOUTUBE, ONLINE, CUSTOM, NONE }

data class Song(
    val title: String,
    val artist: String,
    val url: String,
    val album: String = "",
    val coverMode: CoverMode = CoverMode.YOUTUBE,
    /** Path of the user-chosen cover image (only used when coverMode == CUSTOM). */
    val coverPath: String? = null,
    /** Cover art URL found by the online lookup (used when coverMode == ONLINE). */
    val coverUrl: String? = null,
    /** True when artist/title came from an online match or from the user. */
    val verified: Boolean = false,
    val durationSec: Int = 0,
    val genre: String = ""
)

val Song.videoId: String
    get() = url.substringAfter("v=", "").substringBefore("&").ifBlank { url.substringAfterLast('/') }

enum class SongStatus(val label: String) {
    PENDING("Pending"),
    CONVERTING("Converting"),
    COMPLETED("Completed"),
    SKIPPED("Skipped"),
    FAILED("Failed")
}

data class SongItem(
    val song: Song,
    val status: SongStatus = SongStatus.PENDING,
    /** Short reason shown under a failed song. */
    val error: String? = null,
    /** Short info shown under a converted song, e.g. "Synced lyrics". */
    val note: String? = null
)

enum class Phase { IDLE, EXTRACTING, MATCHING, CONVERTING, UPDATING }

data class Summary(
    val total: Int,
    val completed: Int,
    val failed: Int,
    val skipped: Int,
    val stopped: Boolean,
    val syncedLyrics: Int,
    val plainLyrics: Int
)

data class DialogInfo(
    val title: String,
    val message: String
)

data class UiState(
    val songs: List<SongItem> = emptyList(),
    val phase: Phase = Phase.IDLE,
    val statusText: String = "Ready",
    val statusIsError: Boolean = false,
    val progressLabel: String = "Waiting for playlist...",
    /** Number of songs fully handled so far (converted/skipped/failed, or matched while matching). */
    val doneCount: Int = 0,
    /** How many songs the current matching run covers. */
    val matchTotal: Int = 0,
    /** 1-based index of the song currently being converted. */
    val currentIndex: Int = 0,
    /** 0..100 download progress of the song currently being converted. */
    val currentSongProgress: Float = 0f,
    val summary: Summary? = null,
    val dialog: DialogInfo? = null
) {
    val busy: Boolean get() = phase != Phase.IDLE
}

package com.musicconverter.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    sharedUrl: String?,
    onSharedUrlConsumed: () -> Unit
) {
    val context = LocalContext.current
    val state by Converter.state.collectAsState()

    var url by rememberSaveable { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var showBulkEdit by remember { mutableStateOf(false) }

    // A link shared from the YouTube app fills the field and starts extraction.
    LaunchedEffect(sharedUrl) {
        if (sharedUrl != null) {
            url = sharedUrl
            onSharedUrlConsumed()
            Converter.extract(context, sharedUrl)
        }
    }

    fun beginConversion() {
        Converter.convert(context)
        ConversionService.start(context)
    }

    // Android 13+ needs a runtime permission to show the progress notification.
    // Conversion works either way; this only affects whether the notification is visible.
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { beginConversion() }

    fun onStartClicked() {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            beginConversion()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Music Playlist Converter") },
                actions = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Match artist & cover art") },
                            enabled = !state.busy && state.songs.any { !it.song.verified },
                            onClick = {
                                menuOpen = false
                                Converter.matchUnverified(context)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Update yt-dlp") },
                            enabled = !state.busy,
                            onClick = {
                                menuOpen = false
                                Converter.updateEngine(context)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Reset history") },
                            enabled = !state.busy,
                            onClick = {
                                menuOpen = false
                                Converter.resetHistory(context)
                            }
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(horizontal = 16.dp)
                .fillMaxSize()
        ) {
            Text(
                "Extract and convert YouTube playlists into tagged MP3 files with lyrics.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("YouTube playlist URL") },
                singleLine = true,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { Converter.extract(context, url) },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Extract Playlist") }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (state.songs.isEmpty()) "Playlist Songs" else "Playlist Songs (${state.songs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { showBulkEdit = true },
                    enabled = !state.busy && state.songs.isNotEmpty()
                ) { Text("Edit all") }
            }
            if (state.songs.isNotEmpty()) {
                Text(
                    "Artist, album, genre and cover art are matched automatically. Tap a song to correct anything.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))

            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(state.songs, key = { index, item -> "$index-${item.song.url}" }) { index, item ->
                    SongRow(
                        item = item,
                        enabled = !state.busy,
                        onClick = { editingIndex = index }
                    )
                    HorizontalDivider()
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(state.progressLabel, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))

            if (state.phase == Phase.EXTRACTING || state.phase == Phase.UPDATING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else if (state.phase == Phase.MATCHING) {
                val fraction =
                    if (state.matchTotal == 0) 0f
                    else (state.doneCount.toFloat() / state.matchTotal).coerceIn(0f, 1f)
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            } else {
                val total = state.songs.size
                val partial = if (state.phase == Phase.CONVERTING) state.currentSongProgress / 100f else 0f
                val fraction =
                    if (total == 0) 0f else ((state.doneCount + partial) / total).coerceIn(0f, 1f)
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.phase == Phase.CONVERTING || state.phase == Phase.MATCHING) {
                    Button(onClick = { Converter.cancel() }) { Text("Stop") }
                } else {
                    Button(
                        onClick = { onStartClicked() },
                        enabled = !state.busy && state.songs.isNotEmpty()
                    ) { Text("Start Conversion") }
                }
                OutlinedButton(onClick = { openMusicFolder(context) }) { Text("Open Folder") }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        url = ""
                        Converter.clear(context)
                    },
                    enabled = !state.busy
                ) { Text("Clear") }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                state.statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.statusIsError) MaterialTheme.colorScheme.error else Color(0xFF2E7D32)
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    // ---- song editor ------------------------------------------------------
    editingIndex?.let { index ->
        state.songs.getOrNull(index)?.let { current ->
            SongEditorDialog(
                song = current.song,
                onDismiss = { editingIndex = null },
                onSave = { updated ->
                    Converter.updateSong(context, index, updated)
                    editingIndex = null
                }
            )
        }
    }

    if (showBulkEdit) {
        BulkEditDialog(onDismiss = { showBulkEdit = false })
    }

    // ---- summary + message dialogs -----------------------------------------
    state.summary?.let { s ->
        AlertDialog(
            onDismissRequest = { Converter.dismissSummary() },
            title = { Text(if (s.stopped) "Conversion Stopped" else "Conversion Summary") },
            text = {
                Text(
                    "Total: ${s.total}\nCompleted: ${s.completed}\nFailed: ${s.failed}\nSkipped: ${s.skipped}\n\n" +
                        "Synced lyrics: ${s.syncedLyrics}\nPlain lyrics: ${s.plainLyrics}\n\n" +
                        "Saved to Music/${MusicLibrary.FOLDER_NAME}"
                )
            },
            confirmButton = { TextButton(onClick = { Converter.dismissSummary() }) { Text("OK") } }
        )
    }

    state.dialog?.let { d ->
        AlertDialog(
            onDismissRequest = { Converter.dismissDialog() },
            title = { Text(d.title) },
            text = { Text(d.message) },
            confirmButton = { TextButton(onClick = { Converter.dismissDialog() }) { Text("OK") } }
        )
    }
}

// ---------------------------------------------------------------------------
// Song row + cover thumbnail
// ---------------------------------------------------------------------------

@Composable
private fun SongRow(item: SongItem, enabled: Boolean, onClick: () -> Unit) {
    val statusColor = if (item.status == SongStatus.COMPLETED) {
        Color(0xFF2E7D32)
    } else if (item.status == SongStatus.FAILED) {
        MaterialTheme.colorScheme.error
    } else if (item.status == SongStatus.CONVERTING) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CoverThumb(song = item.song, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(item.song.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                item.song.artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!item.song.verified) {
                Text(
                    "Unverified - tap to check",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
            if (!item.note.isNullOrBlank()) {
                Text(
                    item.note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (item.status == SongStatus.FAILED && !item.error.isNullOrBlank()) {
                Text(
                    item.error,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            item.status.label,
            style = MaterialTheme.typography.labelMedium,
            color = statusColor
        )
    }
}

@Composable
private fun CoverThumb(song: Song, size: Dp) {
    // Reloads whenever anything about the song changes (cover mode / url / path ...).
    val bitmap by produceState<Bitmap?>(null, song) {
        value = CoverArt.preview(song)
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Cover art",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text("\u266A", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------------------
// Edit one song
// ---------------------------------------------------------------------------

@Composable
private fun SongEditorDialog(
    song: Song,
    onDismiss: () -> Unit,
    onSave: (Song) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf(song.title) }
    var artist by remember {
        mutableStateOf(if (song.artist.equals("Unknown", ignoreCase = true)) "" else song.artist)
    }
    var album by remember { mutableStateOf(song.album) }
    var genre by remember { mutableStateOf(song.genre) }
    var coverMode by remember { mutableStateOf(song.coverMode) }
    var coverPath by remember { mutableStateOf(song.coverPath) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val path = CoverArt.importCustom(context, uri, song.videoId)
                if (path != null) {
                    coverPath = path
                    coverMode = CoverMode.CUSTOM
                } else {
                    Toast.makeText(context, "Could not read that image", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val working = song.copy(
        title = title,
        artist = artist,
        album = album,
        genre = genre,
        coverMode = coverMode,
        coverPath = coverPath
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit song") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CoverThumb(song = working, size = 96.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        if (song.coverUrl != null) {
                            TextButton(onClick = {
                                coverMode = CoverMode.ONLINE
                                coverPath = null
                            }) { Text("Matched cover") }
                        }
                        TextButton(onClick = {
                            coverMode = CoverMode.YOUTUBE
                            coverPath = null
                        }) { Text("YouTube thumbnail") }
                        TextButton(onClick = {
                            picker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }) { Text("Choose image...") }
                        TextButton(onClick = {
                            coverMode = CoverMode.NONE
                            coverPath = null
                        }) { Text("No cover") }
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = { Text("Artist") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it },
                    label = { Text("Album (optional)") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = genre,
                    onValueChange = { genre = it },
                    label = { Text("Genre (optional)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Lyrics are looked up automatically when the song is converted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    working.copy(
                        title = title.trim().ifBlank { song.title },
                        artist = artist.trim().ifBlank { "Unknown" },
                        album = album.trim(),
                        genre = genre.trim()
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// ---------------------------------------------------------------------------
// Edit every song at once
// ---------------------------------------------------------------------------

@Composable
private fun BulkEditDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var artist by remember { mutableStateOf("") }
    var album by remember { mutableStateOf("") }
    var genre by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val path = CoverArt.importCustom(context, uri, "all")
                if (path != null) {
                    Converter.applyToAll(context, coverMode = CoverMode.CUSTOM, coverPath = path)
                    Toast.makeText(context, "Cover applied to all songs", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Could not read that image", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit all songs") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Artist, album and genre are applied when you tap Apply. Leave a field empty to keep " +
                        "each song's current value.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = { Text("Artist for all songs") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it },
                    label = { Text("Album for all songs") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = genre,
                    onValueChange = { genre = it },
                    label = { Text("Genre for all songs") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text("Cover art (applied immediately)", style = MaterialTheme.typography.titleSmall)
                OutlinedButton(
                    onClick = {
                        Converter.applyToAll(context, coverMode = CoverMode.ONLINE)
                        Toast.makeText(context, "Using matched covers", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Use matched covers") }
                OutlinedButton(
                    onClick = {
                        Converter.applyToAll(context, coverMode = CoverMode.YOUTUBE)
                        Toast.makeText(context, "Using YouTube thumbnails", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Use YouTube thumbnails") }
                OutlinedButton(
                    onClick = {
                        Converter.applyToAll(context, coverMode = CoverMode.NONE)
                        Toast.makeText(context, "Covers removed", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Remove all covers") }
                OutlinedButton(
                    onClick = {
                        picker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Choose one image for all...") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Converter.applyToAll(context, artist = artist, album = album, genre = genre)
                onDismiss()
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

/** ui.py: open_downloads - opens Music/MusicConverter in the system file manager. */
private fun openMusicFolder(context: Context) {
    try {
        val uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Music/${MusicLibrary.FOLDER_NAME}"
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(
            context,
            "Your songs are in Music/${MusicLibrary.FOLDER_NAME}",
            Toast.LENGTH_LONG
        ).show()
    }
}

package com.audiosuite.player

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

// ---------------------------------------------------------------------- helpers
fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = when (Store.theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}

@Composable
fun TextDialog(
    title: String, label: String, initial: String = "", confirm: String = "Save",
    onDone: (String) -> Unit, onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }) },
        confirmButton = { TextButton(onClick = { onDone(text) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------------- root
@Composable
fun Root() {
    var tab by remember { mutableStateOf(0) }
    var showNow by remember { mutableStateOf(false) }

    LaunchedEffect(Hub.ready, pendingUri) {
        val u = pendingUri
        if (Hub.ready && u != null) {
            Hub.playUri(u)
            pendingUri = null
            showNow = true
        }
    }
    BackHandler(enabled = showNow) { showNow = false }

    if (showNow) {
        NowPlaying(onClose = { showNow = false })
        return
    }

    Scaffold(
        bottomBar = {
            Column {
                if (Hub.currentKey != null) MiniPlayer(onOpen = { showNow = true })
                NavigationBar {
                    NavigationBarItem(selected = tab == 0, onClick = { tab = 0 },
                        icon = { Icon(Icons.Filled.LibraryMusic, null) }, label = { Text("Library") })
                    NavigationBarItem(selected = tab == 1, onClick = { tab = 1 },
                        icon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) }, label = { Text("Playlists") })
                    NavigationBarItem(selected = tab == 2, onClick = { tab = 2 },
                        icon = { Icon(Icons.Filled.Bookmark, null) }, label = { Text("Bookmarks") })
                    NavigationBarItem(selected = tab == 3, onClick = { tab = 3 },
                        icon = { Icon(Icons.Filled.Settings, null) }, label = { Text("Settings") })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> LibraryScreen()
                1 -> PlaylistsScreen()
                2 -> BookmarksScreen(onPlayed = { showNow = true })
                else -> SettingsScreen()
            }
        }
    }
}

@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().clickable { onOpen() }) {
        Column {
            LinearProgressIndicator(
                progress = { if (Hub.durationMs > 0) (Hub.positionMs.toFloat() / Hub.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Hub.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    if (Hub.artist.isNotEmpty()) Text(Hub.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = { Hub.back10() }) { Icon(Icons.Filled.Replay10, "Back 10 seconds") }
                IconButton(onClick = { Hub.togglePlay() }) {
                    Icon(if (Hub.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause")
                }
                IconButton(onClick = { Hub.next() }) { Icon(Icons.Filled.SkipNext, "Next") }
            }
        }
    }
}

// ---------------------------------------------------------------------- library
@Composable
fun LibraryScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("folders") } // folders | all | fav | unplayed
    var openFolder by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var addTo by remember { mutableStateOf<Track?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
                try {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {
                }
            }
            Store.addFolder(uri.toString())
            rescan(ctx, scope, true)
        }
    }

    BackHandler(enabled = openFolder != null) { openFolder = null }

    val tracks = Store.tracks
    val q = query.trim().lowercase()
    val searching = q.isNotEmpty()
    val folderMap = remember(tracks) { tracks.groupBy { it.folder } }

    val list: List<Track>? = when {
        searching -> tracks.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q) || it.folder.lowercase().contains(q)
        }
        mode == "all" -> tracks
        mode == "fav" -> tracks.filter { it.key in Store.favorites }
        mode == "unplayed" -> tracks.filter { it.key !in Store.played }
        openFolder != null -> folderMap[openFolder] ?: emptyList()
        else -> null // show folder list
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                label = { Text("Search songs, artists, folders") }, modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { picker.launch(null) }) { Icon(Icons.Filled.Add, "Add folder") }
        }
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mode == "folders", onClick = { mode = "folders"; openFolder = null }, label = { Text("Folders") })
            FilterChip(selected = mode == "all", onClick = { mode = "all" }, label = { Text("All") })
            FilterChip(selected = mode == "fav", onClick = { mode = "fav" }, label = { Text("Favorites") })
            FilterChip(selected = mode == "unplayed", onClick = { mode = "unplayed" }, label = { Text("Unplayed") })
        }
        if (Store.scanning) {
            Text("Scanning... ${Store.scanCount} files", Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
        }

        if (Store.folders.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No music folders yet", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("Choose the folders that hold your Opus, M4A, MP3 or FLAC files.")
                Spacer(Modifier.height(16.dp))
                Button(onClick = { picker.launch(null) }) { Text("Add folder") }
            }
        } else if (list == null) {
            val names = folderMap.keys.sortedWith { a, b -> naturalCompare(a, b) }
            if (names.isEmpty() && !Store.scanning) {
                Column(Modifier.padding(24.dp)) {
                    Text("No audio found yet.")
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { rescan(ctx, scope, false) }) { Text("Scan folders") }
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(names) { f ->
                    val n = folderMap[f]?.size ?: 0
                    Column(Modifier.fillMaxWidth().clickable { openFolder = f }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(f.substringAfterLast('/'), style = MaterialTheme.typography.bodyLarge)
                        Text("$n files  -  $f", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Divider()
                }
            }
        } else {
            if (openFolder != null && !searching && mode == "folders") {
                Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { openFolder = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Text(openFolder!!.substringAfterLast('/'), style = MaterialTheme.typography.titleMedium)
                }
            }
            TrackList(list, onAddToPlaylist = { addTo = it })
        }
    }

    addTo?.let { t -> AddToPlaylistDialog(t.key) { addTo = null } }
}

@Composable
fun TrackList(list: List<Track>, onAddToPlaylist: (Track) -> Unit, onRemove: ((Track) -> Unit)? = null) {
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(list) { _, t ->
            TrackRow(t, onClick = { Hub.playQueue(list, t.key) }, onAddToPlaylist = { onAddToPlaylist(t) }, onRemove = onRemove?.let { f -> { f(t) } })
            Divider()
        }
    }
}

@Composable
fun TrackRow(t: Track, onClick: () -> Unit, onAddToPlaylist: () -> Unit, onRemove: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    val pos = Store.positions[t.key] ?: 0L
    val isCurrent = Hub.currentKey == t.key
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (t.key in Store.played) {
                    Icon(Icons.Filled.Check, "Played", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.size(4.dp))
                }
                Text(
                    t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            val sub = listOf(t.artist, if (t.durationMs > 0) fmtTime(t.durationMs) else "").filter { it.isNotEmpty() }.joinToString("  -  ")
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (pos > 0 && t.durationMs > 0 && t.key !in Store.played) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { (pos.toFloat() / t.durationMs).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(end = 8.dp))
            }
        }
        IconButton(onClick = { Store.toggleFavorite(t.key) }) {
            Icon(if (t.key in Store.favorites) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite")
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Add to playlist") }, onClick = { menu = false; onAddToPlaylist() })
                if (onRemove != null) DropdownMenuItem(text = { Text("Remove from playlist") }, onClick = { menu = false; onRemove() })
            }
        }
    }
}

@Composable
fun AddToPlaylistDialog(key: String, onDismiss: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        TextDialog("New playlist", "Name", confirm = "Create", onDone = {
            val p = Store.createPlaylist(it)
            Store.addToPlaylist(p.id, key)
            onDismiss()
        }, onDismiss = { creating = false })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to playlist") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Store.playlists.forEach { p ->
                    TextButton(onClick = { Store.addToPlaylist(p.id, key); onDismiss() }) { Text(p.name) }
                }
                TextButton(onClick = { creating = true }) { Text("+ New playlist") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

// ---------------------------------------------------------------------- playlists
@Composable
fun PlaylistsScreen() {
    var open by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    BackHandler(enabled = open != null) { open = null }

    val pl = Store.playlists.firstOrNull { it.id == open }
    if (pl != null) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                IconButton(onClick = { open = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text(pl.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { Store.deletePlaylist(pl.id); open = null }) { Icon(Icons.Filled.Delete, "Delete playlist") }
            }
            val tracks = pl.keys.mapNotNull { Store.byKey(it) }
            if (tracks.isEmpty()) Text("Empty. Use the three-dot menu on a song to add it here.", Modifier.padding(16.dp))
            TrackList(tracks, onAddToPlaylist = {}, onRemove = { Store.removeFromPlaylist(pl.id, it.key) })
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Playlists", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { creating = true }) { Icon(Icons.Filled.Add, "New playlist") }
        }
        if (Store.playlists.isEmpty()) Text("No playlists yet.", Modifier.padding(16.dp))
        LazyColumn {
            items(Store.playlists) { p ->
                Column(Modifier.fillMaxWidth().clickable { open = p.id }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(p.name, style = MaterialTheme.typography.bodyLarge)
                    Text("${p.keys.size} songs", style = MaterialTheme.typography.bodySmall)
                }
                Divider()
            }
        }
    }
    if (creating) TextDialog("New playlist", "Name", confirm = "Create", onDone = { Store.createPlaylist(it); creating = false }, onDismiss = { creating = false })
}

// ---------------------------------------------------------------------- bookmarks
@Composable
fun BookmarksScreen(onPlayed: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Text("Bookmarks", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(12.dp))
        if (Store.bookmarks.isEmpty()) Text("No bookmarks yet. Add one from the Now Playing screen.", Modifier.padding(16.dp))
        LazyColumn {
            items(Store.bookmarks.sortedByDescending { it.created }) { b ->
                val t = Store.byKey(b.key)
                Row(
                    Modifier.fillMaxWidth().clickable {
                        if (t != null) {
                            Hub.playQueue(listOf(t), t.key, b.posMs)
                            onPlayed()
                        }
                    }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(t?.title ?: b.key.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        Text(fmtTime(b.posMs) + if (b.note.isNotEmpty()) "  -  ${b.note}" else "", style = MaterialTheme.typography.bodySmall)
                        if (t == null) Text("File not in library", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    IconButton(onClick = { Store.deleteBookmark(b.id) }) { Icon(Icons.Filled.Delete, "Delete bookmark") }
                }
                Divider()
            }
        }
    }
}

// ---------------------------------------------------------------------- now playing
@Composable
fun NowPlaying(onClose: () -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var bookmarkDialog by remember { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    var sleepMenu by remember { mutableStateOf(false) }
    val key = Hub.currentKey
    val dur = Hub.durationMs.coerceAtLeast(1L)

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Spacer(Modifier.weight(1f))
            if (key != null) {
                IconButton(onClick = { Store.toggleFavorite(key) }) {
                    Icon(if (key in Store.favorites) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite")
                }
            }
        }
        Spacer(Modifier.height(32.dp))
        Text(Hub.title, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (Hub.artist.isNotEmpty()) Text(Hub.artist, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(24.dp))

        Slider(
            value = (drag ?: (Hub.positionMs.toFloat() / dur)).coerceIn(0f, 1f),
            onValueChange = { drag = it },
            onValueChangeFinished = {
                drag?.let { Hub.seekTo((it * dur).toLong()) }
                drag = null
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmtTime(drag?.let { (it * dur).toLong() } ?: Hub.positionMs), style = MaterialTheme.typography.bodySmall)
            Text(fmtTime(Hub.durationMs), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            IconButton(onClick = { Hub.previous() }) { Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(32.dp)) }
            IconButton(onClick = { Hub.back10() }) { Icon(Icons.Filled.Replay10, "Back 10 seconds", Modifier.size(32.dp)) }
            IconButton(onClick = { Hub.togglePlay() }, modifier = Modifier.size(72.dp)) {
                Icon(if (Hub.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause", Modifier.size(56.dp))
            }
            IconButton(onClick = { Hub.forward30() }) { Icon(Icons.Filled.Forward30, "Forward 30 seconds", Modifier.size(32.dp)) }
            IconButton(onClick = { Hub.next() }) { Icon(Icons.Filled.SkipNext, "Next", Modifier.size(32.dp)) }
        }
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = { Hub.toggleShuffle() }) {
                Icon(Icons.Filled.Shuffle, "Shuffle", tint = if (Store.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { Hub.cycleRepeat() }) {
                Icon(
                    if (Store.repeatMode == 2) Icons.Filled.RepeatOne else Icons.Filled.Repeat, "Repeat",
                    tint = if (Store.repeatMode != 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { bookmarkDialog = true }) { Icon(Icons.Filled.BookmarkAdd, "Add bookmark") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                OutlinedButton(onClick = { speedMenu = true }) { Text("Speed ${speedLabel(Store.speed)}x") }
                DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f).forEach { s ->
                        DropdownMenuItem(text = { Text("${speedLabel(s)}x") }, onClick = { Hub.setSpeed(s); speedMenu = false })
                    }
                }
            }
            Box {
                val remaining = if (Hub.sleepEndsAt > 0) ((Hub.sleepEndsAt - System.currentTimeMillis() + Hub.positionMs * 0) / 60000 + 1) else 0
                val label = when {
                    Hub.sleepEndOfTrack -> "Sleep: end of track"
                    Hub.sleepEndsAt > 0 -> "Sleep: $remaining min"
                    else -> "Sleep timer"
                }
                OutlinedButton(onClick = { sleepMenu = true }) { Text(label) }
                DropdownMenu(expanded = sleepMenu, onDismissRequest = { sleepMenu = false }) {
                    DropdownMenuItem(text = { Text("Off") }, onClick = { Hub.setSleep(0, false); sleepMenu = false })
                    listOf(15, 30, 45, 60, 90).forEach { m ->
                        DropdownMenuItem(text = { Text("$m minutes") }, onClick = { Hub.setSleep(m, false); sleepMenu = false })
                    }
                    DropdownMenuItem(text = { Text("End of this track") }, onClick = { Hub.setSleep(0, true); sleepMenu = false })
                }
            }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Skip silence")
            Spacer(Modifier.size(8.dp))
            Switch(checked = Store.skipSilence, onCheckedChange = { Hub.setSkipSilence(it) })
        }
    }

    if (bookmarkDialog && key != null) {
        TextDialog("Bookmark at ${fmtTime(Hub.positionMs)}", "Note (optional)", confirm = "Add", onDone = {
            Store.addBookmark(key, Hub.positionMs, it)
            bookmarkDialog = false
        }, onDismiss = { bookmarkDialog = false })
    }
}

fun speedLabel(s: Float): String = if (s == s.toInt().toFloat()) s.toInt().toString() else s.toString()

// ---------------------------------------------------------------------- settings
@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf("") }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) {
            msg = try {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(Store.exportBackup().toByteArray()) }
                "Backup saved."
            } catch (e: Exception) {
                "Backup failed: ${e.message}"
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            msg = try {
                val text = ctx.contentResolver.openInputStream(uri)?.use { String(it.readBytes()) } ?: ""
                if (Store.importBackup(text)) "Backup restored (merged with current data)." else "That file is not a valid backup."
            } catch (e: Exception) {
                "Restore failed: ${e.message}"
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Settings", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(16.dp))

        Text("Theme", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (v, l) ->
                FilterChip(selected = Store.theme == v, onClick = { Store.theme = v; Store.save() }, label = { Text(l) })
            }
        }
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Skip silence", Modifier.weight(1f))
            Switch(checked = Store.skipSilence, onCheckedChange = { Hub.setSkipSilence(it) })
        }
        Spacer(Modifier.height(16.dp))

        Text("Music folders", style = MaterialTheme.typography.titleMedium)
        if (Store.folders.isEmpty()) Text("None added yet (use + on the Library tab).", style = MaterialTheme.typography.bodySmall)
        Store.folders.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Uri.decode(f).substringAfterLast("tree/"), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                IconButton(onClick = { Store.removeFolder(f) }) { Icon(Icons.Filled.Delete, "Remove folder") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { rescan(ctx, scope, true) }, enabled = !Store.scanning) { Text("Scan new files") }
            OutlinedButton(onClick = { rescan(ctx, scope, false) }, enabled = !Store.scanning) { Text("Full rescan (refresh tags)") }
        }
        if (Store.scanning) Text("Scanning... ${Store.scanCount} files", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))

        Text("Equalizer and bass boost", style = MaterialTheme.typography.titleMedium)
        if (!Fx.supported) {
            Text("Start playing a song first (or this phone does not offer an equalizer).", style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Enabled", Modifier.weight(1f))
            Switch(checked = Store.eqEnabled, onCheckedChange = { Store.eqEnabled = it; Store.save(); Fx.apply() })
        }
        Fx.freqs.forEachIndexed { i, hz ->
            val level = Store.eqLevels.getOrElse(i) { 0 }
            Text(if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = level.toFloat(), valueRange = Fx.minLevel.toFloat()..Fx.maxLevel.toFloat(),
                onValueChange = {
                    val l = Store.eqLevels.toMutableList()
                    while (l.size <= i) l.add(0)
                    l[i] = it.toInt()
                    Store.eqLevels = l
                    Fx.apply()
                },
                onValueChangeFinished = { Store.save() },
            )
        }
        Text("Bass boost", style = MaterialTheme.typography.bodySmall)
        Slider(
            value = Store.bass.toFloat(), valueRange = 0f..1000f,
            onValueChange = { Store.bass = it.toInt(); Fx.apply() },
            onValueChangeFinished = { Store.save() },
        )
        Spacer(Modifier.height(16.dp))

        Text("Backup", style = MaterialTheme.typography.titleMedium)
        Text("Playlists, favorites, bookmarks, played marks and resume positions.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { export.launch("audio-player-backup.json") }) { Text("Export") }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("Restore") }
        }
        if (msg.isNotEmpty()) Text(msg, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(32.dp))
    }
}

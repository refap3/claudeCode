package uk.deprec.drsmobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.deprec.drsmobile.BuildConfig
import uk.deprec.drsmobile.Credentials
import uk.deprec.drsmobile.DrsApp
import uk.deprec.drsmobile.Ids
import uk.deprec.drsmobile.Node
import uk.deprec.drsmobile.mb
import java.text.DateFormat
import java.util.Date

// ---------------------------------------------------------------- shared list

@OptIn(ExperimentalFoundationApi::class)
@UnstableApi
@Composable
fun NodeList(
    app: DrsApp,
    player: PlayerConnection,
    ui: PlayerUi,
    nodes: List<Node>,
    onFolder: (Node.Folder) -> Unit,
    modifier: Modifier = Modifier,
    empty: String = "Nothing here",
    onRemove: ((List<String>) -> Unit)? = null,
) {
    val posVersion by app.positions.version.collectAsStateWithLifecycle()
    val dlVersion by app.downloads.version.collectAsStateWithLifecycle()
    val dlProgress by app.downloads.progress.collectAsStateWithLifecycle(emptyMap())
    val selected = remember(nodes) { mutableStateListOf<String>() }
    val tracks = remember(nodes) { nodes.filterIsInstance<Node.Track>() }

    Column(modifier) {
        if (selected.isNotEmpty()) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { selected.clear() }) { Icon(Icons.Filled.Close, "Clear selection") }
                    Text("${selected.size} selected", Modifier.weight(1f))
                    IconButton(onClick = { selected.clear(); selected.addAll(tracks.map { it.path }) }) { Icon(Icons.Filled.SelectAll, "Select all") }
                    IconButton(onClick = { app.downloads.enqueue(selected.toList()); selected.clear() }) { Icon(Icons.Filled.Download, "Download") }
                    IconButton(onClick = { player.enqueue(ordered(tracks, selected)); selected.clear() }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue") }
                    if (onRemove != null) IconButton(onClick = { onRemove(selected.toList()); selected.clear() }) { Icon(Icons.Filled.PlaylistRemove, "Remove from list") }
                    FilledIconButton(onClick = { player.play(ordered(tracks, selected)); selected.clear() }) { Icon(Icons.Filled.PlayArrow, "Play selected") }
                }
            }
        }
        if (nodes.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(nodes, key = { it.id }) { n ->
                when (n) {
                    is Node.Folder -> FolderRow(n) { onFolder(n) }
                    is Node.Track -> {
                        posVersion; dlVersion // recompose on change
                        val sel = n.path in selected
                        TrackRow(
                            app, n, ui.currentPath == n.path, sel, selected.isNotEmpty(), dlProgress[n.path],
                            onClick = {
                                if (selected.isNotEmpty()) { if (sel) selected.remove(n.path) else selected.add(n.path) }
                                else player.play(tracks.map { it.path }, tracks.indexOf(n))
                            },
                            onLongClick = { if (sel) selected.remove(n.path) else selected.add(n.path) },
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
}

private fun ordered(tracks: List<Node.Track>, selected: List<String>): List<String> {
    val s = selected.toSet()
    return tracks.map { it.path }.filter { it in s }
}

@Composable
private fun FolderRow(f: Node.Folder, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(f.title, style = MaterialTheme.typography.titleMedium)
            if (f.subtitle.isNotEmpty()) Text(f.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Filled.ChevronRight, null)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@UnstableApi
@Composable
private fun TrackRow(
    app: DrsApp, t: Node.Track, playing: Boolean, selected: Boolean, selecting: Boolean, dl: Float?,
    onClick: () -> Unit, onLongClick: () -> Unit,
) {
    val progress = app.positions.get(t.path)
    val downloaded = app.downloads.isDownloaded(t.path)
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surface
    Row(
        Modifier.fillMaxWidth().background(bg).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(16.dp, 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            selecting -> Icon(if (selected) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank, null)
            playing -> Icon(Icons.Filled.GraphicEq, null, tint = MaterialTheme.colorScheme.primary)
            else -> Icon(Icons.Filled.PlayArrow, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                t.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
                color = if (progress?.finished == true) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            Text(t.subtitle + if (progress?.finished == true) " · played" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (progress != null && !progress.finished && progress.positionMs > 0) {
                LinearProgressIndicator(progress = { progress.fraction }, Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp))
            }
        }
        when {
            downloaded -> Icon(Icons.Filled.DownloadDone, "Downloaded", Modifier.padding(start = 8.dp), tint = MaterialTheme.colorScheme.primary)
            dl != null -> CircularProgressIndicator(progress = { dl }, Modifier.padding(start = 8.dp).size(22.dp), strokeWidth = 3.dp)
        }
    }
}

// ---------------------------------------------------------------- browse

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun BrowseScreen(app: DrsApp, player: PlayerConnection, ui: PlayerUi, modifier: Modifier) {
    val st by app.index.state.collectAsStateWithLifecycle()
    var stack by rememberSaveable { mutableStateOf(listOf(Ids.ROOT)) }
    val id = stack.last()
    val posVersion by app.positions.version.collectAsStateWithLifecycle()
    val nodes = remember(st.version, id, if (id == Ids.CONTINUE) posVersion else 0) { app.browse(app.index.current, id) }
    val scope = rememberCoroutineScope()
    BackHandler(enabled = stack.size > 1) { stack = stack.dropLast(1) }
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Remove all?") },
        text = { Text("Empties the Continue listening list. The recordings and their saved positions are kept; a recording comes back when you play it again.") },
        confirmButton = { TextButton(onClick = { app.positions.hide(app.positions.unfinished()); confirmClear = false }) { Text("Remove all") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )

    Column(modifier) {
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            title = { Text(app.index.current.title(id), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                if (stack.size > 1) IconButton(onClick = { stack = stack.dropLast(1) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            },
            actions = {
                if (id == Ids.CONTINUE && nodes.isNotEmpty()) IconButton(onClick = { confirmClear = true }) { Icon(Icons.Filled.ClearAll, "Remove all") }
                if (st.busy) CircularProgressIndicator(Modifier.size(22.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { app.scope.launch { app.index.refresh() } }) { Icon(Icons.Filled.Refresh, "Refresh") }
            },
        )
        st.error?.let { Text("Index: $it", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        NodeList(
            app, player, ui, nodes, onFolder = { stack = stack + it.id }, Modifier.weight(1f),
            empty = if (st.tracks == 0) (if (st.busy) "Loading index…" else "No index yet – set the token in Settings") else if (id == Ids.CONTINUE) "No unfinished recordings" else "Empty folder",
            onRemove = if (id == Ids.CONTINUE) app.positions::hide else null,
        )
    }
}

// ---------------------------------------------------------------- search

@UnstableApi
@Composable
fun SearchScreen(app: DrsApp, player: PlayerConnection, ui: PlayerUi, modifier: Modifier) {
    val st by app.index.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var years by rememberSaveable { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Node>>(emptyList()) }
    LaunchedEffect(query, years, st.version) {
        delay(250)
        results = if (query.isBlank()) emptyList() else withContext(Dispatchers.Default) { app.index.current.search(query, years) }
    }
    Column(modifier) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            label = { Text("Search recordings (part of name)") },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
            modifier = Modifier.fillMaxWidth().padding(12.dp, 8.dp),
        )
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = !years, onClick = { years = false }, label = { Text("CLONE + Special") })
            FilterChip(selected = years, onClick = { years = true }, label = { Text("Years") })
            Spacer(Modifier.weight(1f))
            if (query.isNotBlank()) Text("${results.size}${if (results.size >= 1000) "+" else ""} found", style = MaterialTheme.typography.bodySmall)
        }
        NodeList(app, player, ui, results, onFolder = {}, Modifier.weight(1f), empty = if (query.isBlank()) "Type to search" else "No match")
    }
}

// ---------------------------------------------------------------- downloads

@UnstableApi
@Composable
fun DownloadsScreen(app: DrsApp, player: PlayerConnection, ui: PlayerUi, modifier: Modifier) {
    val dlVersion by app.downloads.version.collectAsStateWithLifecycle()
    val dlProgress by app.downloads.progress.collectAsStateWithLifecycle(emptyMap())
    val st by app.index.state.collectAsStateWithLifecycle()
    val paths = remember(dlVersion, dlProgress.keys) { app.downloads.all() }
    Column(modifier) {
        Text("Downloads", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
        Text(
            "Downloaded tracks play offline and are deleted automatically after you've listened to the end.",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (paths.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No downloads. Long-press tracks → download icon.") }
            return@Column
        }
        val ready = paths.filter { app.downloads.isDownloaded(it) }
        LazyColumn(Modifier.fillMaxSize()) {
            items(paths, key = { it }) { p ->
                st.version
                val t = app.index.current.track(p) ?: Node.Track(p, 0)
                val done = app.downloads.isDownloaded(p)
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = done) { player.play(ready, ready.indexOf(p)) }.padding(16.dp, 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = if (ui.currentPath == p) FontWeight.Bold else FontWeight.Normal)
                        val pr = dlProgress[p]
                        Text(
                            when { done -> "Ready · " + t.subtitle; pr != null && pr > 0 -> "Downloading ${(pr * 100).toInt()} %"; else -> "Waiting for network…" },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!done && pr != null) LinearProgressIndicator(progress = { pr }, Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                    IconButton(onClick = { app.downloads.delete(p) }) { Icon(Icons.Filled.Delete, "Delete") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
}

// ---------------------------------------------------------------- settings

@UnstableApi
@Composable
fun SettingsScreen(app: DrsApp, modifier: Modifier) {
    val creds by app.settings.credentials.collectAsStateWithLifecycle()
    val st by app.index.state.collectAsStateWithLifecycle()
    var url by rememberSaveable { mutableStateOf(creds.baseUrl) }
    var id by rememberSaveable { mutableStateOf(creds.clientId) }
    var secret by rememberSaveable { mutableStateOf(creds.clientSecret) }
    var cacheMb by remember { mutableStateOf(-1L) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { cacheMb = withContext(Dispatchers.IO) { app.cache.cacheSpace / (1024 * 1024) } }

    LazyColumn(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Server", style = MaterialTheme.typography.titleLarge) }
        item { OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Base URL (https://…)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)) }
        item { OutlinedTextField(id, { id = it }, Modifier.fillMaxWidth(), label = { Text("CF-Access-Client-Id") }, singleLine = true) }
        item {
            OutlinedTextField(
                secret, { secret = it }, Modifier.fillMaxWidth(), label = { Text("CF-Access-Client-Secret") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
        }
        item {
            Button(onClick = {
                app.settings.save(Credentials(url, id, secret))
                app.scope.launch { app.index.refresh(forceFull = true) }
            }, enabled = url.isNotBlank() && id.isNotBlank() && secret.isNotBlank()) { Text("Save & load index") }
        }
        item { HorizontalDivider() }
        item { Text("Index", style = MaterialTheme.typography.titleLarge) }
        item {
            val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            Column {
                Text("${st.tracks} playable tracks (WMA hidden)")
                Text("Last full scan: " + if (st.lastFull > 0) df.format(Date(st.lastFull)) else "never", style = MaterialTheme.typography.bodySmall)
                Text("Last update: " + if (st.lastRefresh > 0) df.format(Date(st.lastRefresh)) else "never", style = MaterialTheme.typography.bodySmall)
                if (st.busy) Text("Scanning server…", color = MaterialTheme.colorScheme.primary)
                st.error?.let { Text("Error: $it", color = MaterialTheme.colorScheme.error) }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { app.scope.launch { app.index.refresh() } }, enabled = !st.busy) { Text("Quick update") }
                OutlinedButton(onClick = { app.scope.launch { app.index.refresh(forceFull = true) } }, enabled = !st.busy) { Text("Full re-scan") }
            }
        }
        item { HorizontalDivider() }
        item { Text("Stream cache", style = MaterialTheme.typography.titleLarge) }
        item { Text(if (cacheMb >= 0) "$cacheMb MB of ${DrsApp.CACHE_BYTES / (1024 * 1024)} MB used (oldest evicted automatically)" else "…") }
        item {
            OutlinedButton(onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) { app.cache.keys.toList().forEach { runCatching { app.cache.removeResource(it) } } }
                    cacheMb = withContext(Dispatchers.IO) { app.cache.cacheSpace / (1024 * 1024) }
                }
            }) { Text("Clear cache") }
        }
        item { HorizontalDivider() }
        item { Text("About", style = MaterialTheme.typography.titleLarge) }
        item { Text("drsMOBILE version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})") }
    }
}

// ---------------------------------------------------------------- player

@UnstableApi
@Composable
fun MiniPlayer(ui: PlayerUi, player: PlayerConnection, onOpen: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Column {
            if (ui.durationMs > 0) BufferBar(ui.fraction(ui.positionMs), ui.fraction(ui.bufferedMs), Modifier.fillMaxWidth().height(3.dp))
            Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(ui.title.ifEmpty { "–" }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                    Text(
                        if (ui.buffering) "Buffering…" else "${fmt(ui.positionMs)} / ${fmt(ui.durationMs)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = player::prev, enabled = ui.hasPrev) { Icon(Icons.Filled.SkipPrevious, "Previous") }
                IconButton(onClick = player::toggle) { Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause") }
                IconButton(onClick = player::next, enabled = ui.hasNext) { Icon(Icons.Filled.SkipNext, "Next") }
            }
        }
    }
}

private fun PlayerUi.fraction(ms: Long) = if (durationMs > 0) (ms.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

/** Progress bar with three shades: played, buffered, not loaded yet. */
@Composable
private fun BufferBar(played: Float, buffered: Float, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
    Canvas(modifier) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(base, cornerRadius = r)
        drawRoundRect(color.copy(alpha = 0.45f), size = Size(size.width * maxOf(buffered, played), size.height), cornerRadius = r)
        drawRoundRect(color, size = Size(size.width * played, size.height), cornerRadius = r)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun FullPlayer(app: DrsApp, player: PlayerConnection, ui: PlayerUi, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var drag by remember { mutableStateOf<Float?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(ui.index) { if (ui.index >= 0) listState.animateScrollToItem(ui.index) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.ExpandMore, "Close") }
                Text("Now playing", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(12.dp))
            Text(ui.title, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(ui.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            val dur = ui.durationMs.coerceAtLeast(1)
            Slider(
                value = drag ?: (ui.positionMs.toFloat() / dur).coerceIn(0f, 1f),
                onValueChange = { drag = it },
                onValueChangeFinished = { drag?.let { player.seekTo((it * dur).toLong()) }; drag = null },
                enabled = ui.durationMs > 0,
                track = { BufferBar(it.value, ui.fraction(ui.bufferedMs), Modifier.fillMaxWidth().height(8.dp)) },
            )
            Row(Modifier.fillMaxWidth()) {
                Text(fmt(drag?.let { (it * dur).toLong() } ?: ui.positionMs), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.weight(1f))
                if (ui.buffering) Text("Buffering…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                else if (ui.durationMs > 0) Text(if (ui.bufferedMs >= ui.durationMs) "fully buffered" else "buffered ${fmt((ui.bufferedMs - ui.positionMs).coerceAtLeast(0))} ahead", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(fmt(ui.durationMs), style = MaterialTheme.typography.bodySmall)
            }
            ui.error?.let { Text("Player: $it – retrying", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = player::prev, enabled = ui.hasPrev) { Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(36.dp)) }
                TextButton(onClick = { player.skip(-15_000) }) { Text("−15s") }
                FilledIconButton(onClick = player::toggle, Modifier.size(72.dp)) {
                    Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(44.dp))
                }
                TextButton(onClick = { player.skip(30_000) }) { Text("+30s") }
                IconButton(onClick = player::next, enabled = ui.hasNext) { Icon(Icons.Filled.SkipNext, "Next", Modifier.size(36.dp)) }
            }
            if (ui.currentPath != null) {
                val p = ui.currentPath
                val downloaded = app.downloads.isDownloaded(p)
                OutlinedButton(onClick = { app.downloads.enqueue(listOf(p)) }, enabled = !downloaded) {
                    Icon(if (downloaded) Icons.Filled.DownloadDone else Icons.Filled.Download, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (downloaded) "Playing from local copy" else "Download whole track")
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("Queue (${ui.queue.size})", style = MaterialTheme.typography.titleMedium)
            LazyColumn(Modifier.weight(1f), state = listState) {
                itemsIndexed(ui.queue) { i, q ->
                    Row(Modifier.fillMaxWidth().clickable { player.jumpTo(i) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", Modifier.width(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            Text(q.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (i == ui.index) FontWeight.Bold else FontWeight.Normal,
                                color = if (i == ui.index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            Text(q.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        if (i != ui.index) IconButton(onClick = { player.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove") }
                    }
                }
            }
        }
    }
}

fun fmt(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

@Suppress("unused") private fun sizeLabel(b: Long) = mb(b)

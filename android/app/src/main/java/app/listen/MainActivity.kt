package app.listen

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    var controller by mutableStateOf<MediaController?>(null)
    private var connection: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            .split(Regex("\\s+")).firstOrNull { it.startsWith("http") }.orEmpty()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xff00695c),
                primaryContainer = Color(0xffd2f3e7), onPrimaryContainer = Color(0xff00382f),
                surface = Color(0xfffafbf7))) {
                Surface(Modifier.fillMaxSize()) {
                    Screen(application as ListenApp, controller, shared)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, Playback::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        connection = future
        future.addListener({
            if (connection === future) controller = runCatching { future.get() }.getOrNull()
        }, mainExecutor)
    }

    override fun onStop() {
        controller = null
        connection?.let { MediaController.releaseFuture(it) }
        connection = null
        super.onStop()
    }
}

internal fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
private fun Screen(app: ListenApp, player: MediaController?, shared: String) {
    var detailVideo by rememberSaveable { mutableStateOf<Video?>(null) }
    val showDetails: (Video) -> Unit = { detailVideo = it }
    val db = app.library
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var input by rememberSaveable { mutableStateOf(shared) }
    var selected by rememberSaveable { mutableStateOf("") }
    var highlight by rememberSaveable { mutableStateOf("") }
    var showPlayed by rememberSaveable { mutableStateOf(false) }
    var upNext by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val shelves by remember { db.shelves() }.collectAsState(emptyList())
    val queue by remember { db.queue() }.collectAsState(emptyList())
    val downloads by app.downloads.states.collectAsState(emptyMap())
    val current = queue.firstOrNull()
    detailVideo?.let { video ->
        EpisodeSheet(app, video, player, current?.id == video.id, downloads[video.id]?.saved == true) {
            detailVideo = null
        }
    }
    val offline = selected == "#downloads"
    val ids = if (offline) downloads.keys.toList() else emptyList()
    val episodes by remember(selected, ids) {
        if (offline) db.downloads(ids) else db.episodes(selected)
    }.collectAsState(emptyList())
    fun downloadAction(video: Video) {
        val id = video.id
        when {
            downloads[id]?.saved == true -> scope.launch {
                if (!app.downloads.delete(id)) message = "Couldn’t delete the download."
            }
            downloads[id]?.active == true -> app.downloads.cancel(id)
            else -> scope.launch {
                db.ensure(video)
                app.downloads.start(video)
            }
        }
    }
    val shelf = shelves.find { it.playlist.id == selected }
    fun change(video: Video, action: Edit, index: Int = 0) {
        app.commands.trySend(Command(video, action, index))
    }
    fun refresh(id: String) {
        busy = true
        message = ""
        scope.launch {
            try {
                app.refresh(id)
                Refresh.schedule(app)
                selected = id
                upNext = false
                input = ""
            } catch (ex: Exception) {
                ensureActive()
                message = "Couldn’t load playlist. Check your connection and playlist access."
            } finally { busy = false }
        }
    }
    BackHandler(upNext || selected.isNotEmpty()) {
        if (upNext) upNext = false else selected = ""
        message = ""
    }
    Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ selected = ""; upNext = false; message = "" }) { Text("Library") }
            TextButton({
                selected = "#downloads"
                upNext = false
                highlight = ""
                showPlayed = false
                message = ""
            }) { Text("Downloads") }
            Spacer(Modifier.weight(1f))
            TextButton({ upNext = true; message = "" }) { Text("Up Next · ${queue.size}") }
        }
        Text(if (upNext) "Up Next" else if (offline) "Downloads" else shelf?.playlist?.title ?: "Listen",
            style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
        if (upNext) {
            Queue(queue, Modifier.weight(1f), ::change, showDetails)
        } else if (selected.isEmpty()) {
            OutlinedTextField(input, { input = it; message = "" }, Modifier.fillMaxWidth(),
                label = { Text("YouTube playlist or video") }, singleLine = true)
            val list = playlistId(input)
            val video = videoId(input)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (list != null) Button({
                    focus.clearFocus()
                    highlight = video.orEmpty()
                    // An explicitly shared video should still be visible if already played.
                    showPlayed = video != null
                    if (shelves.any { it.playlist.id == list }) {
                        selected = list
                        input = ""
                    } else refresh(list)
                }, enabled = !busy) { Text(if (shelves.any { it.playlist.id == list }) "Open playlist" else "Follow playlist") }
                if (video != null || list == null) Button({
                    focus.clearFocus()
                    if (video == null) message = "Enter a valid YouTube link or video ID."
                    else {
                        change(Video(video, video), Edit.NOW)
                        input = ""
                    }
                }, enabled = player != null) { Text("Play now") }
                if (list == null && video != null) TextButton({
                    focus.clearFocus()
                    downloadAction(Video(video, video))
                }) { Text(downloadActionLabel(downloads[video])) }
            }
            LazyColumn(Modifier.weight(1f)) {
                if (shelves.isEmpty()) item { Text("Share a playlist from YouTube or paste its link here.", Modifier.padding(vertical = 24.dp)) }
                items(shelves) { row ->
                    ListItem(headlineContent = { Text(row.playlist.title) },
                        supportingContent = { Text("${row.remaining} unplayed") },
                        trailingContent = { TextButton({
                            selected = row.playlist.id
                            highlight = ""
                            showPlayed = false
                        }) { Text("Open") } })
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(showPlayed, { showPlayed = !showPlayed }, {
                    Text(if (showPlayed) "Hide played" else "Show played")
                })
                Spacer(Modifier.weight(1f))
                if (!offline) TextButton({ refresh(selected) }, enabled = !busy) { Text("Refresh") }
            }
            val state = rememberLazyListState()
            val visible = if (showPlayed) episodes else episodes.filter { it.finished != true }
            LaunchedEffect(highlight, episodes.size) {
                val index = visible.indexOfFirst { it.video.id == highlight }
                if (index >= 0) state.scrollToItem(index)
            }
            LazyColumn(Modifier.weight(1f), state) {
                if (offline && episodes.isEmpty()) item {
                    Text("Choose More → Download on an episode to save it here.")
                }
                if (visible.isEmpty() && episodes.isNotEmpty()) item {
                    Text("All episodes played. Tap Show played to see them again.",
                        Modifier.padding(vertical = 20.dp))
                }
                items(visible) { row ->
                    val v = row.video
                    val download = downloads[v.id]
                    var menu by remember(v.id) { mutableStateOf(false) }
                    ListItem(modifier = Modifier.clickable(onClickLabel = "Episode details") { showDetails(v) },
                        colors = ListItemDefaults.colors(containerColor = if (v.id == highlight)
                        MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
                        headlineContent = {
                            Text(v.title, color = if (row.finished == true)
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f) else Color.Unspecified)
                        },
                        supportingContent = {
                            Column {
                                Text(when {
                                    !v.available && download?.saved != true -> "Unavailable"
                                    row.finished == true -> "Played"
                                    else -> time(row.ms ?: 0) + " / " + if (v.seconds > 0) time(v.seconds * 1000) else "—"
                                })
                                if (download != null) Text(download.label, color = MaterialTheme.colorScheme.primary)
                            }
                        },
                        trailingContent = {
                            Box {
                                TextButton({ menu = true }) { Text("More") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("Episode details") }, {
                                        menu = false
                                        showDetails(v)
                                    })
                                    if (v.available || download?.saved == true) for ((label, action) in listOf("Play now" to Edit.NOW,
                                        "Play next" to Edit.NEXT, "Add to end" to Edit.END)) {
                                        DropdownMenuItem({ Text(label) }, { menu = false; change(v, action) })
                                    }
                                    if (v.available || download != null) DropdownMenuItem({
                                        Text(downloadActionLabel(download))
                                    }, {
                                        menu = false
                                        downloadAction(v)
                                    })
                                    DropdownMenuItem({ Text(if (row.finished == true) "Mark unplayed" else "Mark played") }, {
                                        menu = false
                                        app.commands.trySend(Mark(v, row.finished != true))
                                    })
                                }
                            }
                        })
                    HorizontalDivider()
                }
            }
        }
        current?.let { video ->
            MiniPlayer(app, player, video, downloads[video.id], showDetails) { downloadAction(video) }
        }
    }
}

@Composable
private fun Queue(queue: List<Video>, modifier: Modifier, change: (Video, Edit, Int) -> Unit,
                  showDetails: (Video) -> Unit) {
    val state = rememberLazyListState()
    LazyColumn(modifier, state) {
        if (queue.isEmpty()) item { Text("Choose Play next or Add to end from a playlist.") }
        itemsIndexed(queue, key = { _, video -> video.id }) { i, video ->
            ListItem(headlineContent = { Text(video.title,
                    Modifier.clickable(onClickLabel = "Episode details") { showDetails(video) },
                    maxLines = 2, overflow = TextOverflow.Ellipsis) },
                leadingContent = {
                    if (i == 0) Text("Now") else Text("☰", Modifier.pointerInput(queue) {
                        var y = 0f
                        detectDragGesturesAfterLongPress(
                            onDragStart = { y = state.layoutInfo.visibleItemsInfo.first { it.index == i }.let { it.offset + it.size / 2f } },
                            onDragEnd = {
                                val target = state.layoutInfo.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2f - y) }
                                if (target != null) change(video, Edit.MOVE, target.index.coerceAtLeast(1))
                            }
                        ) { event, delta -> event.consume(); y += delta.y }
                    }.padding(12.dp))
                },
                trailingContent = { TextButton({ change(video, Edit.REMOVE, 0) }) { Text("Remove") } })
        }
        if (queue.size > 2) item { Text("Hold ☰ and drag to reorder upcoming episodes.") }
    }
}

private fun downloadActionLabel(state: Download?) = when {
    state?.saved == true -> "Delete download"
    state?.active == true -> "Cancel download"
    state != null -> "Retry download"
    else -> "Download"
}

@Composable
private fun MiniPlayer(app: ListenApp, player: MediaController?, video: Video,
                       download: Download?, showDetails: (Video) -> Unit, onDownload: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(video.title, Modifier.weight(1f).clickable(onClickLabel = "Episode details") {
                    showDetails(video)
                }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium)
                TextButton(onDownload) { Text(downloadActionLabel(download)) }
            }
            if (download != null) Text(download.label, style = MaterialTheme.typography.bodySmall)
            PlayerControls(app, player, video)
        }
    }
}

@Composable
internal fun PlayerControls(app: ListenApp, player: MediaController?, video: Video) {
    val status by app.status.collectAsState()
    val format by app.format.collectAsState()
    val deadline by app.sleepDeadline.collectAsState()
    var remaining by remember { mutableLongStateOf(SLEEP_TIMER_MS) }
    LaunchedEffect(deadline) {
        val end = deadline ?: return@LaunchedEffect
        while (true) {
            remaining = (end - SystemClock.elapsedRealtime()).coerceAtLeast(0)
            if (remaining == 0L) break
            delay((remaining - 1) % 1000 + 1)
        }
    }
    var position by remember { mutableLongStateOf(0) }
    var duration by remember { mutableLongStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var drag by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(player, video.id) {
        if (player != null) while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0)
            playing = player.playWhenReady
            speed = player.playbackParameters.speed
            delay(200)
        }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val length = duration.takeIf { it > 0 } ?: (video.seconds * 1000).coerceAtLeast(0)
                Text(time(drag?.toLong() ?: position) + " / " + time(length),
                    style = MaterialTheme.typography.labelLarge)
                Text(listOf(status, format).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall)
            }
            FilterChip(
                selected = deadline != null,
                enabled = player != null,
                onClick = {
                    app.sleepDeadline.value = if (deadline == null)
                        SystemClock.elapsedRealtime() + SLEEP_TIMER_MS else null
                },
                label = { Text(if (deadline == null) "Sleep 10 min" else "Cancel · ${time(remaining + 999)}") }
            )
        }
        Slider(drag ?: position.toFloat(), { drag = it }, valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
            enabled = duration > 0, onValueChangeFinished = {
                drag?.let { player?.seekTo(it.toLong()) }
                drag = null
            })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ player?.seekBack() }) { Text("−15 s") }
            Button({
                if (playing) player?.pause() else app.commands.trySend(Command(video, Edit.NOW))
            }, enabled = player != null) { Text(if (playing) "Pause" else "Play") }
            TextButton({ player?.seekForward() }) { Text("+30 s") }
            TextButton({ player?.setPlaybackSpeed(if (speed >= 2f) 0.75f else speed + .25f) }) { Text("${speed}×") }
        }
    }
}

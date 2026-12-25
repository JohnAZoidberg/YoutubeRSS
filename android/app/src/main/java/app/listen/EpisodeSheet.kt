package app.listen

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.media3.session.MediaController
import kotlinx.coroutines.CancellationException
import java.text.NumberFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeSheet(
    app: ListenApp, video: Video, player: MediaController?,
    current: Boolean, downloaded: Boolean, dismiss: () -> Unit
) {
    var details by remember(video.id) { mutableStateOf<EpisodeDetails?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun open(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No app available to open this link.", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(video.id, attempt) {
        loading = true
        failed = false
        try {
            val cached = if (attempt == 0) app.library.details(video.id) else null
            details = cached ?: app.source.details(video.id)
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }

    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )) {
        val info = details
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Episode details", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(dismiss) { Text("Close") }
            }
            if (current) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
                    Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        PlayerControls(app, player, video)
                    }
                }
            } else {
                Button(
                    onClick = { app.commands.trySend(Command(video, Edit.NOW)) },
                    enabled = player != null && (video.available || downloaded),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (video.available || downloaded) "Play" else "Unavailable") }
            }
            Spacer(Modifier.height(12.dp))
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(info?.title ?: video.title, style = MaterialTheme.typography.headlineSmall)
                if (info != null && info.channel.isNotBlank()) {
                    val channel = info.channelUrl.toUri()
                    if (channel.scheme == "https" && channel.host in setOf("www.youtube.com", "youtube.com")) {
                        Text(info.channel, Modifier.clickable(onClickLabel = "Open channel on YouTube") {
                            open(info.channelUrl)
                        }.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.primary,
                            textDecoration = TextDecoration.Underline, style = MaterialTheme.typography.titleMedium)
                    } else Text(info.channel, style = MaterialTheme.typography.titleMedium)
                }
                val seconds = info?.seconds?.takeIf { it > 0 } ?: video.seconds
                val facts = listOfNotNull(info?.published,
                    seconds.takeIf { it > 0 }?.let { time(it * 1000) },
                    info?.views?.takeIf { it >= 0 }?.let { "${NumberFormat.getIntegerInstance().format(it)} views" })
                if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton({ open(watchUrl(video.id)) }, Modifier.fillMaxWidth()) { Text("Open in YouTube") }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed) Text("Couldn’t load details. Check your connection or open the video on YouTube.")
                if (info != null) {
                    HorizontalDivider()
                    Text("Description", style = MaterialTheme.typography.titleMedium)
                    SelectionContainer {
                        Text(info.description.ifBlank { "No description provided." })
                    }
                }
                if (!loading) TextButton({ attempt++ }) { Text(if (failed) "Retry" else "Refresh details") }
            }
        }
    }
}

package app.listen

import android.app.Application
import android.text.Html
import org.schabi.newpipe.extractor.stream.Description
import androidx.room.Room
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.ContentAvailability
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
open class ListenApp : Application() {
    val downloads by lazy { Downloads(this) }
    var source: YouTubeSource = Extractor { details ->
        try {
            library.save(details)
            library.fillTitle(details.videoId, details.title, details.seconds)
        } catch (_: android.database.sqlite.SQLiteException) {
            // A full disk must not prevent streaming or viewing the fetched details.
        }
    }
    val commands = kotlinx.coroutines.channels.Channel<PlayerCommand>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    val sleepDeadline = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
    val status = kotlinx.coroutines.flow.MutableStateFlow("")
    val format = kotlinx.coroutines.flow.MutableStateFlow("")
    open val library by lazy { Room.databaseBuilder(this, Store::class.java, "library.db").addMigrations(addEpisodeDetails).build().library() }
    private val lock = Mutex()
    suspend fun refresh(id: String) = lock.withLock { library.replace(snapshot(source, id)) }

    override fun onCreate() {
        super.onCreate()
        androidx.media3.common.util.Log.setLogLevel(androidx.media3.common.util.Log.LOG_LEVEL_OFF)
        NewPipe.init(object : Downloader() {
            private val client = OkHttpClient()
            override fun execute(request: Request): Response {
                val builder = okhttp3.Request.Builder().url(request.url())
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                    .method(request.httpMethod(), request.dataToSend()?.toRequestBody())
                request.headers().forEach { (name, values) ->
                    builder.removeHeader(name)
                    values.forEach { builder.addHeader(name, it) }
                }
                return client.newCall(builder.build()).execute().use {
                    Response(it.code, it.message, it.headers.toMultimap(),
                        it.body?.string().orEmpty(), it.request.url.toString())
                }
            }
        })
    }
}

fun videoId(input: String): String? {
    val value = input.trim()
    val id = Regex("[a-zA-Z0-9_-]{11}")
    if (id.matches(value)) return value
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (uri.scheme !in listOf("http", "https")) return null
    val candidate = when (uri.host?.lowercase()) {
        "youtu.be" -> uri.path.removePrefix("/")
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com" ->
            if (uri.path == "/watch") uri.rawQuery?.split('&')
                ?.firstOrNull { it.startsWith("v=") }?.drop(2)
            else uri.path.removePrefix("/shorts/")
        else -> null
    }
    return candidate?.takeIf(id::matches)
}

class Audio(
    val url: String,
    val format: MediaFormat?,
    val codec: String?,
    val progressive: Boolean,
    val offline: Boolean = false,
    val trackType: AudioTrackType? = null,
    val trackName: String? = null,
    val autoDubbed: Boolean = false
)

// YouTube can list all of the auto-dubs before the original for each codec.
fun selectAudio(options: List<Audio>): Audio? {
    val playable = options.filter {
        it.progressive && !it.autoDubbed && it.url.startsWith("https://") && when (it.format) {
            MediaFormat.M4A -> it.codec == "mp4a.40.2"
            MediaFormat.WEBMA_OPUS, MediaFormat.OPUS -> it.codec == "opus"
            else -> false
        }
    }
    return playable.firstOrNull { it.trackType == AudioTrackType.ORIGINAL }
        ?: playable.firstOrNull { it.trackType == null }
}

class UnsupportedAudio : Exception()

fun watchUrl(id: String) = "https://www.youtube.com/watch?v=$id"

private fun Description?.plainText(): String {
    if (this == null) return ""
    return if (type() == Description.Type.HTML)
        Html.fromHtml(content(), Html.FROM_HTML_MODE_COMPACT).toString().trim()
    else content()
}

fun interface YouTubeSource {
    suspend fun details(id: String): EpisodeDetails = error("No episode details")
    suspend fun firstPage(id: String): Batch = error("No playlist source")
    suspend fun resolve(id: String): Audio
}

class Extractor(private val cache: suspend (EpisodeDetails) -> Unit) : YouTubeSource {
    override suspend fun details(id: String) = withContext(Dispatchers.IO) {
        val page = ServiceList.YouTube.getStreamExtractor(watchUrl(id))
        page.fetchPage()
        val details = EpisodeDetails(id, page.name, page.uploaderName,
            runCatching { page.uploaderUrl }.getOrDefault(""),
            page.description.plainText(),
            runCatching { page.uploadDate?.offsetDateTime()?.toLocalDate()?.toString() }.getOrNull(),
            runCatching { page.length }.getOrDefault(0L),
            runCatching { page.viewCount }.getOrDefault(-1L))
        cache(details)
        details
    }

    override suspend fun firstPage(id: String) = withContext(Dispatchers.IO) {
        val url = "https://www.youtube.com/playlist?list=$id"
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, url)
        check(info.errors.isEmpty())
        batch(url, info.name, info.relatedItems, info.nextPage)
    }
    override suspend fun resolve(id: String) = withContext(Dispatchers.IO) {
        val info = StreamInfo.getInfo(ServiceList.YouTube, watchUrl(id))
        // Reuse the metadata already fetched for playback and downloads.
        if (!info.uploaderName.isNullOrBlank() && !info.description?.content().isNullOrBlank()) {
            cache(EpisodeDetails(id, info.name, info.uploaderName, info.uploaderUrl.orEmpty(),
                info.description.plainText(), info.uploadDate?.offsetDateTime()?.toLocalDate()?.toString(),
                info.duration, info.viewCount))
        }
        selectAudio(info.audioStreams.map {
            Audio(it.content, it.format, it.codec,
                it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP,
                trackType = it.audioTrackType,
                trackName = it.audioTrackName,
                autoDubbed = it.itagItem?.isAutoGenerated == true)
        }) ?: throw UnsupportedAudio()
    }
}

fun playlistId(text: String): String? {
    val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
    if (uri.scheme !in listOf("https","http") ||
        uri.host !in listOf("www.youtube.com","youtube.com","m.youtube.com","youtu.be","music.youtube.com")) return null
    return uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("list=") }?.drop(5)
        ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{2,128}")) }
}

class Batch(val title: String, val videos: List<Video>, val next: (suspend () -> Batch)?)

suspend fun snapshot(source: YouTubeSource, id: String): Snapshot {
    var page = source.firstPage(id)
    val playlist = Playlist(id, page.title)
    val videos = mutableListOf<Video>()
    while (true) {
        videos.addAll(page.videos)
        page = page.next?.invoke() ?: break
    }
    return Snapshot(playlist, videos)
}

private fun batch(url: String, title: String, items: List<StreamInfoItem>, next: Page?): Batch {
    val videos = items.map { item ->
        val available = item.contentAvailability in listOf(ContentAvailability.AVAILABLE, ContentAvailability.UNKNOWN)
        Video(requireNotNull(videoId(item.url)), item.name, item.duration, available)
    }
    return Batch(title, videos, if (!Page.isValid(next)) null else suspend {
        withContext(Dispatchers.IO) {
            val page = PlaylistInfo.getMoreItems(ServiceList.YouTube, url, next)
            check(page.errors.isEmpty())
            batch(url, title, page.items, page.nextPage)
        }
    })
}

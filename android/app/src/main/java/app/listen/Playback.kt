package app.listen

import android.os.SystemClock
import androidx.core.net.toUri
import androidx.core.content.edit
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import java.io.IOException
import java.net.UnknownHostException

class Retry {
    private var used = false
    fun allow(status: Int?): Boolean {
        if (used || status !in listOf(401, 403, 410)) return false
        used = true
        return true
    }
}

const val SLEEP_TIMER_MS = 10 * 60 * 1000L

sealed interface PlayerCommand
private data class SleepExpired(val deadline: Long) : PlayerCommand
data class Mark(val video: Video, val finished: Boolean) : PlayerCommand
data class Command(val video: Video, val edit: Edit, val index: Int = 0, val completed: Boolean = false) : PlayerCommand
private class Lookup(cause: Exception) : IOException("Lookup failed", cause)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Playback : MediaSessionService(), Player.Listener {
    private val app get() = application as ListenApp
    private val db get() = app.library
    private val scope = MainScope()
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private var current: Video? = null
    private var retry = Retry()
    private var finishing = false
    @Volatile private var cached: Pair<String, Audio>? = null

    // Only stable identifiers enter the session. Media3 calls this on its loading thread.
    private fun resolve(id: String): Audio {
        // Range requests must use the same encoding until Media3 is prepared again.
        cached?.takeIf { it.first == id }?.let { return it.second }
        val file = app.episodeFile(id)
        if (file.isFile) {
            app.format.value = "Offline copy"
            val local = Audio(file.toURI().toString(), null, null, true, offline = true)
            cached = id to local
            return local
        }
        return try {
            val audio = runBlocking { app.source.resolve(id) }
            cached = id to audio
            app.format.value = listOfNotNull(audio.trackName, audio.format, audio.codec).joinToString(" · ")
            audio
        } catch (ex: Exception) {
            throw Lookup(ex)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val factory = ResolvingDataSource.Factory(DefaultDataSource.Factory(this)) { spec ->
            spec.withUri(resolve(requireNotNull(spec.uri.lastPathSegment)).url.toUri())
        }
        player = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(factory)
            .setLoadErrorHandlingPolicy(object : DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                    if (info.exception is Lookup || info.exception is InvalidResponseCodeException) return C.TIME_UNSET
                    return super.getRetryDelayMsFor(info)
                }
            }))
            .setSeekBackIncrementMs(15000).setSeekForwardIncrementMs(30000).build().apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_NETWORK)
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
                setPlaybackSpeed(getSharedPreferences("player", 0).getFloat("speed", 1f))
                addListener(this@Playback)
            }
        session = MediaSession.Builder(this, player).build()
        scope.launch {
            loadHead(false)
            for (command in app.commands) {
                if (command is SleepExpired) {
                    // Serialize expiry with changes to Up Next, including automatic advance.
                    if (app.sleepDeadline.compareAndSet(command.deadline, null)) {
                        player.pause()
                    }
                    continue
                }
                if (command is Mark) {
                    if (current?.id == command.video.id) {
                        player.pause()
                        player.seekTo(0)
                    }
                    db.save(Progress(command.video.id, 0, command.finished))
                    continue
                }
                val (video, action, index, completed) = command as Command
                if (completed && current?.id != video.id) continue
                val advance = action == Edit.REMOVE && player.playWhenReady
                if (completed) db.complete(video) else db.change(video, action, index)
                loadHead(action == Edit.NOW || advance, action == Edit.NOW)
            }
        }
        scope.launch {
            app.sleepDeadline.collectLatest { deadline ->
                if (deadline == null) return@collectLatest
                // elapsedRealtime includes sleep and is independent of playback speed and seeks.
                while (true) {
                    val remaining = deadline - SystemClock.elapsedRealtime()
                    if (remaining <= 0) break
                    delay(minOf(remaining, 1000L))
                }
                app.commands.send(SleepExpired(deadline))
            }
        }
        scope.launch {
            while (isActive) {
                delay(4000)
                if (player.isPlaying) save()
            }
        }
    }

    private suspend fun loadHead(play: Boolean, explicit: Boolean = false) {
        val head = db.queue().first().firstOrNull()
        if (current?.id == head?.id) {
            if (explicit) {
                retry = Retry()
                val source = cached?.second
                if (source != null && head != null) {
                    val saved = withContext(Dispatchers.IO) { app.episodeFile(head.id).isFile }
                    if (saved != source.offline) {
                        val item = player.currentMediaItem
                        val position = player.currentPosition
                        player.stop()
                        cached = null
                        if (item != null) player.setMediaItem(item, position)
                    }
                }
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
            return
        }
        save()
        current = null
        player.pause()
        player.clearMediaItems()
        cached = null
        retry = Retry()
        app.format.value = ""
        app.status.value = ""
        finishing = false
        if (head == null) {
            app.sleepDeadline.value = null
            return
        }
        val position = db.progress(head.id)?.ms ?: 0L
        current = head
        player.setMediaItem(MediaItem.Builder().setMediaId(head.id).setUri("listen://video/${head.id}")
            .setMediaMetadata(MediaMetadata.Builder().setTitle(head.title).build()).build(), position)
        if (play) {
            player.prepare()
            player.play()
        } else app.status.value = "Paused"
    }

    private fun save(force: Boolean = false) {
        val item = current ?: return
        if (finishing) return
        val progress = Progress(item.id, player.currentPosition, false)
        if (force || progress.ms > 0 || player.isPlaying) scope.launch { db.save(progress) }
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        getSharedPreferences("player", 0).edit { putFloat("speed", playbackParameters.speed) }
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) save(force = true)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) save()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val item = current ?: return
        if (player.playerError != null) return
        app.status.value = when (player.playbackState) {
            Player.STATE_BUFFERING -> "Buffering…"
            Player.STATE_ENDED -> {
                if (!finishing) {
                    finishing = true
                    app.commands.trySend(Command(item, Edit.REMOVE, completed = true))
                }
                "Finished"
            }
            else -> if (player.isPlaying) "Playing" else "Paused"
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        val causes = generateSequence<Throwable>(error) { it.cause }.take(12).toList()
        val code = causes.filterIsInstance<InvalidResponseCodeException>().firstOrNull()?.responseCode
        cached = null
        if (retry.allow(code)) {
            val position = player.currentPosition
            scope.launch {
                yield()
                if (player.playerError === error) {
                    player.seekTo(position)
                    player.prepare()
                }
            }
            return
        }
        player.pause()
        app.status.value = when {
            code != null -> "Playback rejected · HTTP $code"
            causes.any { it is UnsupportedAudio } -> "No supported original audio stream."
            causes.any { it is UnknownHostException } ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "Offline · Check your connection."
            causes.any { it is Lookup } -> "Lookup failed · Video unavailable or access blocked."
            else -> "Playback failed · ${error.errorCodeName}"
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        val item = current
        val ms = player.currentPosition
        if (!finishing && item != null && ms > 0) runBlocking { db.save(Progress(item.id, ms, false)) }
        scope.cancel()
        app.sleepDeadline.value = null
        session.release()
        player.release()
        super.onDestroy()
    }
}

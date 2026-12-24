package app.listen

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import android.content.pm.ServiceInfo
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val TAG = "offline-audio"
private const val PREFIX = "episode:"
private val client = OkHttpClient()

fun ListenApp.episodeFile(id: String): File {
    require(videoId(id) == id)
    return downloads.directory.resolve("$id.audio")
}

data class Download(val label: String, val saved: Boolean = false, val active: Boolean = false)

private fun size(bytes: Long) = "%.1f MB".format(bytes / 1_000_000.0)

class Downloads(private val app: ListenApp) {
    // Initialized once per process, before any worker can create its temporary file.
    internal val directory by lazy {
        app.noBackupFilesDir.resolve("episodes").also { dir ->
            dir.listFiles()?.filter { it.extension == "part" }?.forEach { it.delete() }
        }
    }

    private val manager get() = WorkManager.getInstance(app)
    private val changes = MutableStateFlow(0)

    // WorkManager prunes finished requests. Completed files remain authoritative.
    val states = combine(manager.getWorkInfosByTagFlow(TAG), changes) { jobs, _ ->
        val states = mutableMapOf<String, Download>()
        for (job in jobs) {
            val id = job.tags.firstOrNull { it.startsWith(PREFIX) }?.removePrefix(PREFIX) ?: continue
            when (job.state) {
                WorkInfo.State.RUNNING -> states[id] = Download(
                    job.progress.getString("label") ?: "Downloading…", active = true)
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> states[id] = Download("Queued", active = true)
                WorkInfo.State.FAILED -> states.putIfAbsent(id, Download(job.outputData.getString("error") ?: "Download failed"))
                else -> Unit
            }
        }
        directory.listFiles()?.forEach {
            if (it.extension == "audio" && it.length() > 0)
                states[it.nameWithoutExtension] = Download("Downloaded · ${size(it.length())}", saved = true)
        }
        states.toMap()
    }.flowOn(Dispatchers.IO)

    fun start(video: Video) {
        val id = video.id
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf("id" to id, "title" to video.title.take(200)))
            .addTag(TAG).addTag(PREFIX + id)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        manager.enqueueUniqueWork(PREFIX + id, ExistingWorkPolicy.KEEP, request)
    }

    fun cancel(id: String) {
        manager.cancelUniqueWork(PREFIX + id)
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        val file = app.episodeFile(id)
        val removed = file.delete() || !file.exists()
        changes.update { it + 1 }
        removed
    }
}

private const val CHUNK = 1024L * 1024
private val rangePattern = Regex("""bytes (\d+)-(\d+)/(\d+)""")
private class Rejected(val status: Int) : IOException()

// Publish only a complete response. Interrupted transfers never become playable.
internal suspend fun saveAudio(file: File, write: suspend (OutputStream) -> Unit) {
    val dir = requireNotNull(file.parentFile)
    dir.mkdirs()
    val temp = File.createTempFile(file.name, ".part", dir)
    try {
        temp.outputStream().use { write(it) }
        currentCoroutineContext().ensureActive()
        if (temp.length() == 0L || !temp.renameTo(file)) throw IOException("Incomplete audio")
    } finally {
        temp.delete()
    }
}

private suspend fun copyResponse(
    input: InputStream, out: OutputStream, expected: Long, progress: suspend (Long) -> Unit
) {
    val bytes = ByteArray(65536)
    var written = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val n = input.read(bytes)
        if (n < 0) break
        written += n
        if (expected >= 0 && written > expected) throw IOException("Excess audio data")
        out.write(bytes, 0, n)
        progress(written)
    }
    if (expected >= 0 && written != expected) throw IOException("Truncated audio")
}

internal suspend fun downloadAudio(
    file: File, url: String, http: OkHttpClient = client, progress: suspend (Long, Long) -> Unit
) = saveAudio(file) { out ->
    val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
    var offset = 0L
    var length = -1L
    do {
        currentCoroutineContext().ensureActive()
        val end = if (length < 0) CHUNK - 1 else minOf(length - 1, offset + CHUNK - 1)
        val part = request.header("Range", "bytes=$offset-$end").build()
        http.newCall(part).execute().use { response ->
            if (response.code == 200 && offset == 0L && response.header("Content-Range") == null) {
                // A server that ignores Range can still supply a complete file.
                val body = requireNotNull(response.body)
                copyResponse(body.byteStream(), out, body.contentLength()) { progress(it, body.contentLength()) }
                return@saveAudio
            }
            if (response.code != 206) throw Rejected(response.code)
            val range = rangePattern.matchEntire(response.header("Content-Range").orEmpty())
                ?: throw IOException("Missing or malformed Content-Range")
            val (start, last, total) = range.destructured
            if (length < 0) length = total.toLong()
            val expectedEnd = minOf(end, length - 1)
            if (length <= offset || total.toLong() != length || start.toLong() != offset ||
                last.toLong() != expectedEnd) throw IOException("Inconsistent audio range")
            copyResponse(requireNotNull(response.body).byteStream(), out, expectedEnd - offset + 1) {
                progress(offset + it, length)
            }
            offset = expectedEnd + 1
        }
    } while (offset < length)
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private fun foreground(): ForegroundInfo {
        val notifications = applicationContext.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(TAG, "Episode downloads", NotificationManager.IMPORTANCE_LOW)
        )
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val notification = Notification.Builder(applicationContext, TAG)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading episode")
            .setContentText(inputData.getString("title"))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
        return ForegroundInfo(id.hashCode() or 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as ListenApp
        val id = requireNotNull(inputData.getString("id"))
        val file = app.episodeFile(id)
        if (file.exists()) return@withContext Result.success()
        val retry = Retry()
        try {
            setForeground(foreground())
            var rejected: Int
            do {
                val audio = app.source.resolve(id)
                var next = 0L
                try {
                    downloadAudio(file, audio.url) { total, length ->
                        if (SystemClock.elapsedRealtime() >= next) {
                            val label = if (length > 0) "${total * 100 / length}% of ${size(length)}" else size(total)
                            setProgress(workDataOf("label" to "Downloading · $label"))
                            next = SystemClock.elapsedRealtime() + 500
                        }
                    }
                    return@withContext Result.success()
                } catch (e: Rejected) {
                    // A fresh URL may refer to a different encoding. Restart from byte zero.
                    rejected = e.status
                }
            } while (retry.allow(rejected))
            Result.failure(workDataOf("error" to "Download failed · HTTP $rejected"))
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val message = if (e is UnsupportedAudio) "Unsupported audio" else "Download failed · Check connection and storage"
            Result.failure(workDataOf("error" to message))
        }
    }
}

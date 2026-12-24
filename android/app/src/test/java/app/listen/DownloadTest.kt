package app.listen

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class DownloadTest {
    @get:Rule val folder = TemporaryFolder()

    private val url = "https://example.org/episode"
    private val file get() = folder.root.resolve("episode.audio")

    private fun server(reply: Response.Builder.(String) -> Unit) =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(206).message("Fixture").apply {
                    reply(requireNotNull(request.header("Range")))
                }.build()
        }.build()

    @Test fun sequentialRangesAndShortFinalChunk() = runBlocking {
        val payload = ByteArray(2097200) { (it % 251).toByte() }
        val requests = mutableListOf<String>()
        val client = server { range ->
            requests.add(range)
            val (start, end) = range.removePrefix("bytes=").split("-").map(String::toInt)
            header("Content-Range", "bytes $start-$end/${payload.size}")
            body(payload.copyOfRange(start, end + 1).toResponseBody())
        }
        var previous = 0L
        downloadAudio(file, url, client) { count, length ->
            assertFalse(file.exists())
            assertEquals(payload.size.toLong(), length)
            assertTrue(count > previous)
            previous = count
        }
        assertEquals(listOf("bytes=0-1048575", "bytes=1048576-2097151", "bytes=2097152-2097199"), requests)
        assertEquals(payload.size.toLong(), previous)
        assertArrayEquals(payload, file.readBytes())
    }

    @Test fun serverIgnoresFirstRange() = runBlocking {
        val payload = byteArrayOf(1, 2, 3)
        val client = server { code(200).body(payload.toResponseBody()) }
        downloadAudio(file, url, client) { _, _ -> }
        assertArrayEquals(payload, file.readBytes())
    }

    @Test fun badSecondResponseNeverPublishesPartialFile() = runBlocking {
        for (fault in listOf("offset", "length", "truncated", "missing", "ignored", "rejected")) {
            val client = server { range ->
                if (range == "bytes=0-1048575") {
                    header("Content-Range", "bytes 0-1048575/1048578")
                    body(ByteArray(1048576).toResponseBody())
                } else {
                    body(byteArrayOf(1, 2).toResponseBody())
                    when (fault) {
                        "offset" -> header("Content-Range", "bytes 0-1/1048578")
                        "length" -> header("Content-Range", "bytes 1048576-1048577/1048579")
                        "truncated" -> header("Content-Range", "bytes 1048576-1048577/1048578")
                            .body(byteArrayOf(1).toResponseBody())
                        "ignored" -> code(200)
                        "rejected" -> code(403)
                        "missing" -> Unit
                    }
                }
            }
            val result = runCatching { downloadAudio(file, url, client) { _, _ -> } }
            assertTrue(fault, result.exceptionOrNull() is IOException)
            assertTrue(fault, folder.root.listFiles()!!.isEmpty())
        }
    }

    @Test fun cancelledTransferCleansUp() = runBlocking {
        val client = server {
            header("Content-Range", "bytes 0-1/2")
            body(byteArrayOf(1, 2).toResponseBody())
        }
        val stopped = runCatching {
            downloadAudio(file, url, client) { _, _ -> throw CancellationException() }
        }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}

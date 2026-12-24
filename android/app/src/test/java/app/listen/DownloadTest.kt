package app.listen

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class DownloadTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun publishOnlyCompleteAudio() = runBlocking {
        val file = folder.root.resolve("episode.audio")
        val payload = ByteArray(150000) { it.toByte() }
        val counts = mutableListOf<Long>()
        saveAudio(file, payload.inputStream(), payload.size.toLong()) {
            assertFalse(file.exists())
            counts.add(it)
        }
        assertEquals(payload.size.toLong(), counts.last())
        assertArrayEquals(payload, file.readBytes())
    }

    @Test fun cancelOrTruncateLeavesNothingPlayable() = runBlocking {
        val file = folder.root.resolve("episode.audio")
        val partial = byteArrayOf(1, 2)
        val short = runCatching { saveAudio(file, partial.inputStream(), 10) {} }
        assertTrue(short.exceptionOrNull() is IOException)
        val stopped = runCatching {
            saveAudio(file, partial.inputStream(), -1) { throw CancellationException() }
        }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}

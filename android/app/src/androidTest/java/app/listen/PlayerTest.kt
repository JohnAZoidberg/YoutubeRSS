package app.listen

import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.C
import org.junit.*
import org.junit.Assert.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.datasource.DataSpec
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun pauseSeekResume() {
        val app = ui.activity.application as ListenApp
        val file = ui.activity.cacheDir.resolve("silence.wav")
        val size = 8000 * 90
        file.writeBytes(ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(size + 36).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(8000).putInt(8000)
            putShort(1).putShort(8).put("data".toByteArray()).putInt(size)
            put(ByteArray(size) { 128.toByte() })
        }.array())
        val attempts = AtomicInteger()
        val resolutions = AtomicInteger()
        val videoId = "offline1234"
        val local = app.episodeFile(videoId)
        runBlocking {
            saveAudio(local) { out -> file.inputStream().use { it.copyTo(out) } }
        }
        ui.runOnIdle {
            app.source = YouTubeSource { id ->
                if (id == "blocked1234") {
                    attempts.incrementAndGet()
                    throw InvalidResponseCodeException(403, "Forbidden", null, emptyMap(),
                        DataSpec(android.net.Uri.EMPTY), byteArrayOf())
                }
                resolutions.incrementAndGet()
                Audio(file.toURI().toString(), null, "PCM", true)
            }
        }
        ui.onNode(hasSetTextAction()).performTextInput(videoId)
        ui.onNodeWithText("Play now").performClick()
        ui.waitUntil(10000) { app.status.value == "Playing" }
        ui.waitUntil(5000) { ui.onAllNodesWithText("Pause").fetchSemanticsNodes().isNotEmpty() }
        val before = SystemClock.elapsedRealtime()
        ui.onNodeWithText("Sleep 10 min").performClick()
        val deadline = requireNotNull(app.sleepDeadline.value)
        assertTrue(deadline in (before + 600000L)..(SystemClock.elapsedRealtime() + 600000L))
        ui.onNodeWithText("Cancel ·", substring = true).performClick()
        assertNull(app.sleepDeadline.value)
        ui.onNodeWithText("Pause").performClick()
        ui.waitUntil(5000) { app.status.value == "Paused" }
        ui.onNodeWithText("+30 s").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Play").fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle {
            assertFalse(ui.activity.controller!!.playWhenReady)
            assertTrue(ui.activity.controller!!.currentPosition >= 30000)
            assertTrue(ui.activity.controller!!.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
            assertFalse(ui.activity.controller!!.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
        }
        assertEquals(0, resolutions.get())
        assertEquals("Offline copy", app.format.value)
        runBlocking { assertTrue(app.downloads.delete(videoId)) }
        assertFalse(local.exists())
        ui.activityRule.scenario.recreate()
        ui.waitUntil(5000) { ui.activity.controller != null }
        ui.onNodeWithText("Play").performClick()
        ui.waitUntil(5000) { app.status.value == "Playing" }

        assertEquals(1, resolutions.get())
        ui.runOnIdle { assertTrue(ui.activity.controller!!.currentPosition >= 30000) }
        app.commands.trySend(Command(Video("third123456", "Third"), Edit.END))
        app.commands.trySend(Command(Video("blocked1234", "Second"), Edit.NEXT))
        ui.waitUntil(5000) { runBlocking { app.library.ids().size == 3 } }
        // Advance the deadline instead of making every test run wait ten minutes.
        ui.onNodeWithText("Sleep 10 min").performClick()
        app.sleepDeadline.value = SystemClock.elapsedRealtime() + 500
        ui.waitUntil(5000) { app.status.value == "Paused" && app.sleepDeadline.value == null }
        ui.runOnIdle {
            assertFalse(ui.activity.controller!!.playWhenReady)
            assertTrue(ui.activity.controller!!.currentPosition >= 30000)
        }
        runBlocking {
            assertEquals(listOf(videoId, "blocked1234", "third123456"), app.library.ids())
            assertFalse(app.library.progress(videoId)!!.finished)
        }
        ui.waitUntil(5000) { ui.onAllNodesWithText("Play").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Play").performClick()
        ui.waitUntil(5000) { app.status.value == "Playing" }
        ui.runOnIdle { ui.activity.controller!!.seekTo(89500) }
        ui.waitUntil(15000) { app.status.value.contains("403") }
        assertEquals(2, attempts.get())
        runBlocking {
            assertTrue(app.library.progress(videoId)!!.finished)
            assertEquals(listOf("blocked1234", "third123456"), app.library.ids())
        }
    }
}

package app.listen

import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat.*

class TrialTest {
    @Test fun links() {
        val id = "y3FBkaiQajw"
        assertEquals(id, videoId("https://youtu.be/$id?t=10"))
        assertEquals(id, videoId("https://www.youtube.com/watch?list=x&v=$id"))
        assertNull(videoId("https://example.com/watch?v=$id"))
        assertNull(videoId("https://youtu.be/short"))
    }

    @Test fun supportedOnly() {
        val url = "https://example.org"
        val rejected = listOf(Audio(url, M4A, "mp4a.40.2", false),
            Audio(url, M4A, "unknown", true), Audio(url, MPEG_4, "avc1", true))
        assertNull(selectAudio(rejected))
        val opus = Audio(url, WEBMA_OPUS, "opus", true)
        assertSame(opus, selectAudio(rejected + opus))
    }

    @Test fun onlyOneRefresh() {
        val retry = Retry()
        assertFalse(retry.allow(500))
        assertFalse(retry.allow(null))
        assertTrue(retry.allow(403))
        assertFalse(retry.allow(410))
    }
}

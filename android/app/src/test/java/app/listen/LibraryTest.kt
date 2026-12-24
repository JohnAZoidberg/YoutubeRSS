package app.listen

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    @Test fun watchAndPlaylist() {
        val url = "https://www.youtube.com/watch?v=y3FBkaiQajw&list=PL123"
        assertEquals("PL123", playlistId(url))
        assertEquals("y3FBkaiQajw", videoId(url))
        assertNull(playlistId("https://example.org/?list=PL123"))
    }

    @Test fun queueEdits() {
        val ids = listOf("a","b","c")
        assertEquals(ids, edit(ids, "c", Edit.END))
        assertEquals(listOf("a","c","b"), edit(ids, "c", Edit.NEXT))
        assertEquals(listOf("a","c","b"), edit(ids, "b", Edit.MOVE, 2))
        assertEquals(listOf("b","a","c"), edit(ids, "b", Edit.NOW))
        assertEquals(listOf("b","c"), edit(ids, "a", Edit.REMOVE))
    }

    @Test fun paginationPreservesOccurrences() = runBlocking {
        val a = Video("a","A")
        val b = Video("b","B")
        val fixture = object : YouTubeSource {
            override suspend fun resolve(id: String): Audio = error("Unexpected resolution")
            override suspend fun firstPage(id: String) = Batch("List", listOf(a,b)) {
                Batch("List", listOf(a), null)
            }
        }
        assertEquals(listOf(a,b,a), snapshot(fixture, "PL").videos)
    }
}

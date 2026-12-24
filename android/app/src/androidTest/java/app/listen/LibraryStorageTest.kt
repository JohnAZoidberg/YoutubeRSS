package app.listen

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LibraryStorageTest {
    @Test fun refreshAndAdvance() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = Room.inMemoryDatabaseBuilder(context, Store::class.java).build()
        try {
            val db = store.library()
            val list = Playlist("pl","Title")
            val a = Video("a","A")
            val b = Video("b","B")
            val c = Video("c","C")
            val original = Snapshot(list, listOf(a,b,a))
            db.replace(original)
            for (video in listOf(a,b,c)) db.change(video, Edit.END)
            db.change(c, Edit.MOVE, 1)
            db.save(Progress("a", 12000, false))
            db.replace(original)
            val broken = object : YouTubeSource {
                override suspend fun resolve(id: String): Audio = error("Unexpected resolution")
                override suspend fun firstPage(id: String) = Batch("List", listOf(c)) { error("Page two") }
            }
            assertTrue(runCatching { db.replace(snapshot(broken,"pl")) }.isFailure)
            assertEquals(listOf(12000L,null,12000L), db.episodes("pl").first().map { it.ms })
            db.replace(Snapshot(list, listOf(b)))
            assertEquals(listOf(a,c,b), db.queue().first())
            db.complete(a)
            db.complete(a)
            assertEquals(listOf(c,b), db.queue().first())
            assertTrue(db.progress("a")!!.finished)
        } finally {
            store.close()
        }
    }
}

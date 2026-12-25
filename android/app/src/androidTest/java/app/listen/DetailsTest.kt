package app.listen

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DetailsTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun openCachedDetailsWithoutPlayback() {
        val app = ui.activity.application as ListenApp
        val video = Video("y3FBkaiQajw", "Fixture episode", 90)
        val played = Video("finished123", "Finished episode", 120)
        val original = runBlocking {
            val queue = app.library.ids()
            app.library.replace(Snapshot(Playlist("test", "Fixture list"), listOf(played, video)))
            app.library.save(Progress(played.id, 0, true))
            app.library.save(Progress(video.id, 30000, false))
            app.library.save(EpisodeDetails(video.id, video.title, "Fixture channel",
                "https://www.youtube.com/channel/example", "Offline description", "2024-01-06", 90, 42))
            queue
        }
        ui.waitUntil(5000) { ui.onAllNodesWithText("Open").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Open").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText(video.title).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(played.title).assertDoesNotExist()
        ui.onNodeWithText("Show played").performClick()
        ui.onNodeWithText(played.title).assertIsDisplayed()
        ui.onNodeWithText("Played").assertIsDisplayed()
        ui.onNodeWithText("Hide played").performClick()
        ui.onNodeWithText(played.title).assertDoesNotExist()
        ui.onNodeWithText(video.title).performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Offline description").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Play").assertHasClickAction()
        ui.onNodeWithText("Fixture channel").assertHasClickAction()
        ui.onNodeWithText("Open in YouTube").assertHasClickAction()
        assertEquals("https://www.youtube.com/watch?v=y3FBkaiQajw", watchUrl(video.id))
        ui.onNodeWithText("Close").performClick()
        runBlocking { assertEquals(original, app.library.ids()) }
    }
}

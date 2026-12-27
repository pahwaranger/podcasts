package io.github.pahwaranger.podcasts

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Walks through the app the way a person does, by tapping what is on the screen.
 *
 * Each test names the journey it covers, numbered as in the design document. They run on simulated Android with
 * a silent player, and on an emulator with the real one.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class JourneyTest {
    @get:Rule(order = 0) val feeds = SampleFeeds()
    @get:Rule(order = 1) val compose = createEmptyComposeRule()

    private lateinit var app: ActivityScenario<MainActivity>

    @Before fun open() { app = ActivityScenario.launch(MainActivity::class.java) }

    @After fun close() = app.close()

    @Test fun journey6_and_9_subscribeWithALink() {
        see("Your new episodes go here")
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))

        see("Subscribed to Night Trains")
        see("Lisbon")
        see("3 hours ago")
        see("Notes for Lisbon")
        see("Vienna")
        see("1 day ago")

        tap(hasText("Library"))
        tap(hasText("Subscriptions"))
        see("Night Trains")
    }

    @Test fun journey9_aBadLinkSaysWhatIsWrong() {
        tap(hasText("Add by RSS link"))
        enter("not a link")
        see("Enter a full link", substring = true)
        enter(feeds.link("/page"))
        see("That link isn’t a podcast feed", substring = true)
        enter(feeds.link("/missing.xml"))
        see("Couldn’t reach that link", substring = true)

        // Still open, so a corrected link goes straight in.
        enter(feeds.host("Night Trains", SampleEpisode("Lisbon", 3)))
        see("Lisbon")
    }

    @Test fun journey6_subscribingTwiceAddsNothing() {
        val link = feeds.host("Night Trains", SampleEpisode("Lisbon", 3))
        subscribe(link)
        see("Lisbon")
        tap(hasText("More"))
        tap(hasContentDescription("Add by RSS link"))
        enter(link)
        see("You already subscribe to Night Trains")
        tap(hasText("Home"))
        see("Lisbon")
        compose.onAllNodesWithText("Lisbon").assertCountEquals(1)
    }

    @Test fun journey1_newEpisodesAppearOnTop() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 30)))
        subscribe(feeds.host("Slow Cooking", SampleEpisode("Beans", 20)))
        see("Beans")
        feeds.host("Night Trains", SampleEpisode("Oslo", 1), SampleEpisode("Lisbon", 30))

        compose.onNode(hasTestTag("feed")).performTouchInput { swipeDown() }

        see("Oslo")
        val order = listOf("Oslo", "Beans", "Lisbon").map { compose.onNode(hasText(it)).fetchSemanticsNode().positionInRoot.y }
        assertEquals("Newest first", order.sorted(), order)
    }

    @Test fun journey2_and_3_playSkipPauseAndPickUpLater() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))
        tap(hasContentDescription("Play Lisbon", substring = true))
        see(hasContentDescription("Pause Lisbon", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        waitFor("the audio to move") { elapsed() >= 2 }

        val before = elapsed()
        tap(inPlayer("Forward 30 seconds"))
        waitFor("30 seconds to be skipped") { elapsed() >= before + 30 }
        tap(inPlayer("Pause"))
        see(inPlayer("Play"))
        val stopped = elapsed()

        // Close the app completely and come back.
        app.close()
        app = ActivityScenario.launch(MainActivity::class.java)

        see(hasContentDescription(" min left", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        see(inPlayer("Play"))
        assertTrue("Was at $stopped, came back at ${elapsed()}", elapsed() in stopped - 1..stopped + 1)

        tap(inPlayer("Back 10 seconds"))
        waitFor("10 seconds to be repeated") { elapsed() in stopped - 11..stopped - 9 }
        tap(inPlayer("Play"))
        waitFor("the audio to carry on") { elapsed() in stopped - 8..stopped + 60 }
        tap(inPlayer("Pause"))
        see(inPlayer("Play"))
    }

    private fun subscribe(link: String) {
        // The empty screen has a button for this. Once you have shows, it is in the Subscriptions page.
        see(hasText("Add by RSS link") or hasText("More"))
        if (compose.onAllNodesWithText("More").fetchSemanticsNodes().isEmpty()) {
            tap(hasText("Add by RSS link"))
            enter(link)
        } else {
            tap(hasText("More"))
            tap(hasContentDescription("Add by RSS link"))
            enter(link)
            waitFor("the dialog to close") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
            tap(hasText("Home"))
        }
        see("More")
    }

    private fun enter(link: String) {
        val field = hasSetTextAction()
        see(field)
        compose.onNode(field).performTextReplacement(link)
        tap(hasText("Subscribe") and hasClickAction())
    }

    private fun inPlayer(label: String) = hasContentDescription(label) and hasAnyAncestor(hasTestTag("player"))

    /** What the player's clock says, in seconds. */
    private fun elapsed(): Int {
        see(hasTestTag("elapsed"))
        val text = compose.onNode(hasTestTag("elapsed")).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.Text)!!.single().text
        return text.split(":").fold(0) { total, part -> total * 60 + part.toInt() }
    }

    private fun see(text: String, substring: Boolean = false) = see(hasText(text, substring = substring))

    private fun see(what: SemanticsMatcher) {
        waitFor(what.description) { compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(what)[0].assertIsDisplayed()
    }

    private fun tap(what: SemanticsMatcher) {
        see(what)
        compose.onAllNodes(what)[0].performClick()
    }

    private fun waitFor(what: String, condition: () -> Boolean) = compose.waitUntil(what, 15_000, condition)
}

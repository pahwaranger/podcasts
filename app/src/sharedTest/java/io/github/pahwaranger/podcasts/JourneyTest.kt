package io.github.pahwaranger.podcasts

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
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

    @Before fun open() {
        ApplicationProvider.getApplicationContext<PodcastsApp>().directoryUrl = feeds.link("/")
        Intents.init()
        launch()
    }

    private fun launch() { app = ActivityScenario.launch(MainActivity::class.java) }

    @After fun close() {
        app.close()
        Intents.release()
    }

    @Test fun journey6_and_9_subscribeWithALink() {
        see("Your new episodes go here")
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))

        see("Subscribed to Night Trains")
        see("Lisbon")
        see("3 hours ago")
        see("Notes for Lisbon")
        see("Vienna")
        see("1 day ago")

        tap(hasText("More"))
        see("Night Trains")
    }

    @Test fun journey6_searchCheckTheShowAndSubscribe() {
        feeds.list("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30))
        feeds.list("Slow Cooking", SampleEpisode("Trains of Thought", 5))

        tap(hasText("Find shows"))
        tap(hasText("Search podcasts"))
        search("trains")
        see("Show results")
        // Matches in episode names come below the shows.
        see("Trains of Thought")
        tap(hasText("Night Trains"))

        see("Night Trains team")
        see("About Night Trains")
        see("Lisbon")
        tap(hasText("Subscribe"))
        see("Subscribed to Night Trains")
        see(hasText("Subscribed") and hasClickAction())

        // The search is still there on the way back, and Home has the episodes.
        tap(hasContentDescription("Back"))
        see("Show results")
        tap(hasText("Home"))
        see("Vienna")
        see("Night Trains")
        compose.onAllNodesWithText("Trains of Thought").assertCountEquals(0)

        // The search is offered again next time.
        tap(hasText("Explore"))
        tap(hasContentDescription("Clear search"))
        tap(hasText("trains"))
        see("Show results")
    }

    @Test fun journey6_subscribeFromPopularAndChangeYourMind() {
        feeds.list("Night Trains", SampleEpisode("Lisbon", 3))
        tap(hasText("Explore"))
        see("Popular & trending")
        see("Lisbon")
        tap(hasContentDescription("Subscribe to Night Trains"))
        see("Subscribed to Night Trains")

        tap(hasContentDescription("Unsubscribe from Night Trains"))
        tap(hasText("Undo"))
        see(hasContentDescription("Unsubscribe from Night Trains"))
        tap(hasContentDescription("Unsubscribe from Night Trains"))
        see(hasContentDescription("Subscribe to Night Trains"))
        tap(hasText("Home"))
        see("Your new episodes go here")
    }

    @Test fun journey6_aShowThatIsNotListedCanBeAddedByLink() {
        val link = feeds.host("Night Trains", SampleEpisode("Lisbon", 3))
        tap(hasText("Find shows"))
        tap(hasText("Search podcasts"))
        search("night trains")
        see("No shows found")
        tap(hasText("Add by RSS link"))
        enter(link)
        see("Subscribed to Night Trains")
    }

    @Test fun journey6_playWithoutSubscribing() {
        feeds.list("Night Trains", SampleEpisode("Lisbon", 3))
        tap(hasText("Explore"))
        tap(hasContentDescription("Play Lisbon", substring = true))
        see(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        see(hasContentDescription("Pause Lisbon", substring = true))
        tap(hasText("Home"))
        see("Your new episodes go here")
    }

    @Test fun journey7_goThroughTheBackCatalogue() {
        val episodes = (1..30).map { SampleEpisode("Stop $it", it * 24L * 8, "Notes for stop $it. Read &lt;a href=\"https://example.com\"&gt;more&lt;/a&gt;.") }
        subscribe(feeds.host("Night Trains", *episodes.toTypedArray()))
        tap(hasContentDescription("Night Trains", substring = true))
        see("Night Trains team")

        compose.onNode(hasTestTag("show")).performScrollToNode(hasText("Stop 30"))
        tap(hasText("Stop 30"))
        see("Notes for stop 30. Read more.")
        tap(hasContentDescription("Play Stop 30", substring = true))
        see(hasContentDescription("Pause Stop 30", substring = true))

        // From the player back to the show.
        tap(hasText("Stop 30") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(hasText("Night Trains") and hasAnyAncestor(hasTestTag("player")))
        see("Night Trains team")
    }

    @Test fun journey8_bringYourShowsFromAnotherApp() {
        val trains = feeds.host("Night Trains", SampleEpisode("Lisbon", 3))
        val cooking = feeds.host("Slow Cooking", SampleEpisode("Beans", 20))
        choosing(
            """<opml version="1.0"><body><outline text="Travel">
            <outline type="rss" text="Night Trains" xmlUrl="$trains"/></outline>
            <outline type="rss" text="Slow Cooking" xmlUrl="$cooking"/>
            <outline type="rss" text="Gone Quiet" xmlUrl="${feeds.link("/gone.xml")}"/></body></opml>""",
        )
        tap(hasText("Import subscriptions"))
        see("Import 3 shows?")
        see("Night Trains, Slow Cooking, Gone Quiet", substring = true)
        tap(hasText("Import"))

        see("Lisbon")
        see("Beans")
        // A show whose feed is down is kept, and you are told.
        see("Couldn’t update 1 show")
        tap(hasText("More"))
        see("Gone Quiet")

        tap(hasContentDescription("Import subscriptions"))
        see("You already subscribe to every show in that file")
    }

    @Test fun journey8_theWrongFileSaysSo() {
        choosing("Shopping: beans, bread")
        tap(hasText("Import subscriptions"))
        see("That file isn’t a subscription list", substring = true)
    }

    @Test fun journey9_aBadLinkSaysWhatIsWrong() {
        openLinkBox()
        enter("not a link")
        see("Enter a full link", substring = true)
        enter(feeds.link("/page"))
        see("That link isn’t a podcast feed", substring = true)
        enter(feeds.link("/missing.xml"))
        see("Couldn’t reach that link", substring = true)

        // Still open, so a corrected link goes straight in.
        enter(feeds.host("Night Trains", SampleEpisode("Lisbon", 3)))
        see("Subscribed to Night Trains")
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
        launch()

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
        openLinkBox()
        enter(link)
        waitFor("the dialog to close") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
        tap(hasText("Home"))
        see("More")
    }

    private fun openLinkBox() {
        tap(hasText("Library"))
        tap(hasText("Subscriptions"))
        tap(hasContentDescription("Add by RSS link"))
    }

    private fun search(text: String) {
        see(hasSetTextAction())
        compose.onNode(hasSetTextAction()).performTextReplacement(text)
    }

    /** Stands in for Android's file picker, which belongs to another app, and picks a file that says [contents]. */
    private fun choosing(contents: String) {
        val file = File(ApplicationProvider.getApplicationContext<PodcastsApp>().cacheDir, "podcasts.opml")
        file.writeText(contents)
        intending(hasAction(Intent.ACTION_OPEN_DOCUMENT))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(file))))
    }

    private fun enter(link: String) {
        // The search page behind the box may have a text field too.
        val field = hasSetTextAction() and hasAnyAncestor(isDialog())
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

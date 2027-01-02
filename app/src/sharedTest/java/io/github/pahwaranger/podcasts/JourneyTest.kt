package io.github.pahwaranger.podcasts

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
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
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.pahwaranger.podcasts.feed.ListedShow
import io.github.pahwaranger.podcasts.feed.SubscriptionList
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
        ApplicationProvider.getApplicationContext<PodcastsApp>().run {
            directoryUrl = feeds.link("/")
            releasesUrl = feeds.link("/releases")
        }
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
        see("v" + ApplicationProvider.getApplicationContext<PodcastsApp>().version)
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))

        see("Subscribed to Night Trains")
        see("Lisbon")
        see("3 hours ago")
        see("Notes for Lisbon")
        see("Vienna")
        see("1 day ago")

        tap(hasText("See all"))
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
        tap(hasContentDescription("Subscribe to Night Trains"))
        see("Subscribed to Night Trains")
        see(hasContentDescription("Unsubscribe from Night Trains"))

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

    @Test fun journey6_seeMoreOfWhatIsPopular() {
        // Three pages, and the podcasts after the first one only load as you scroll.
        (1..70).forEach { feeds.list("Show $it", SampleEpisode("Episode $it", it.toLong())) }
        tap(hasText("Explore"))
        see("Popular & trending")
        tap(hasText("See more"))
        see("Show 1")
        see(hasContentDescription("Number 1 in the chart"))
        for (reached in listOf(30, 60, 70)) {
            waitFor("Show $reached to load") {
                runCatching { compose.onNode(hasTestTag("popular")).performScrollToNode(hasText("Show $reached")) }.isSuccess
            }
        }
        see(hasContentDescription("Number 70 in the chart"))
        tap(hasContentDescription("Subscribe to Show 70"))
        see("Subscribed to Show 70")
        tap(hasText("Show 70"))
        see("Show 70 team")
        tap(hasContentDescription("Back"))
        see("Show 70")
        tap(hasContentDescription("Back"))
        see("Search podcasts")
    }

    @Test fun journey6_pullDownForWhatIsPopularNow() {
        feeds.list("Night Trains", SampleEpisode("Lisbon", 3))
        tap(hasText("Explore"))
        see("Lisbon")
        feeds.list("Slow Cooking", SampleEpisode("Beans", 1))
        compose.onNode(hasTestTag("explore")).performTouchInput { swipeDown() }
        see("Slow Cooking")
        see("Beans")

        // Without a connection, what was there stays.
        feeds.directoryOffline = true
        compose.onNode(hasTestTag("explore")).performTouchInput { swipeDown() }
        see("Couldn’t load popular shows")
        see("Beans")

        feeds.directoryOffline = false
        feeds.list("Tides", SampleEpisode("Neap", 2))
        compose.onNode(hasTestTag("explore")).performTouchInput { swipeDown() }
        see("Tides")
    }

    @Test fun journey6_playedEpisodesLeaveExploreButCanBeFound() {
        feeds.list("Night Trains", SampleEpisode("Lisbon", 3))
        tap(hasText("Explore"))
        tap(hasContentDescription("Options for Lisbon"))
        tap(hasText("Mark as played"))
        waitFor("Lisbon to go") { compose.onAllNodesWithText("Lisbon").fetchSemanticsNodes().isEmpty() }
        tap(hasText("Undo"))
        see(hasContentDescription("Play Lisbon, 10 min"))
        tap(hasContentDescription("Options for Lisbon"))
        tap(hasText("Mark as played"))
        waitFor("Lisbon to go") { compose.onAllNodesWithText("Lisbon").fetchSemanticsNodes().isEmpty() }

        tap(hasText("Search podcasts"))
        search("lisbon")
        tap(hasContentDescription("Done, mark Lisbon as unplayed"))
        see(hasContentDescription("Play Lisbon, 10 min"))
        tap(hasContentDescription("Back"))
        see(hasContentDescription("Play Lisbon, 10 min"))
    }

    @Test fun journey7_goThroughTheBackCatalogue() {
        val episodes = (1..30).map { SampleEpisode("Stop $it", it * 24L * 8, "Notes for stop $it. ${"The train was late. ".repeat(20)}Read &lt;a href=\"https://example.com\"&gt;more&lt;/a&gt;.") }
        subscribe(feeds.host("Night Trains", *episodes.toTypedArray()))
        tap(hasContentDescription("Night Trains", substring = true))
        see("Night Trains team")

        compose.onNode(hasTestTag("show")).performScrollToNode(hasText("Stop 30"))
        // The message covers the end of the list.
        waitFor("the message to go") { compose.onAllNodesWithText("Subscribed to Night Trains").fetchSemanticsNodes().isEmpty() }
        tap(hasText("Stop 30"))
        // The list that it leaves has the same words and button.
        val onItsPage = hasAnyAncestor(hasTestTag("episode"))
        // Lists show only the start of its notes, and the end comes from the feed.
        see(hasText("The train was late. Read more.", substring = true) and onItsPage)
        tap(hasContentDescription("Play Stop 30", substring = true) and onItsPage)
        see(hasContentDescription("Pause Stop 30", substring = true))

        // From the player back to the show.
        tap(hasText("Stop 30") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(hasText("Night Trains") and hasAnyAncestor(hasTestTag("player")))
        see("Night Trains team")
    }

    @Test fun journey7_keepFewerEpisodesAndLookAtOlderOnes() {
        subscribe(feeds.host("Night Trains", *(1..30).map { SampleEpisode("Stop $it", it * 24L) }.toTypedArray()))
        // The message covers the end of the settings.
        waitFor("the message to go") { compose.onAllNodesWithText("Subscribed to Night Trains").fetchSemanticsNodes().isEmpty() }
        tap(hasText("Settings"))
        compose.onNode(hasText("Database size")).performScrollTo()
        tap(hasText("Database size"))
        see("Episodes to keep")
        val slider = hasContentDescription("Newest episodes per podcast")
        compose.onNode(slider and isNotEnabled()).assertIsDisplayed()

        tap(hasText("Auto") and isOn())
        see(slider and isEnabled())
        compose.onNode(slider).performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        see("Delete 20 older episodes?")
        see("1 of 1 podcast over the limit")
        tap(hasText("Cancel"))
        waitFor("everything to stay") { compose.onAllNodesWithText("1 of 1 podcast over the limit").fetchSemanticsNodes().isEmpty() }

        compose.onNode(slider).performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        see("Delete 10 older episodes?")
        compose.onNode(slider).performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        see("Delete 20 older episodes?")
        tap(hasText("Delete"))
        compose.onNode(hasTestTag("database-size")).performScrollToNode(hasText("10 of 30 episodes kept"))
        see("10 of 30 episodes kept")

        tap(hasContentDescription("Back"))
        compose.onNode(hasText("Database size")).performScrollTo()
        see("up to 10 episodes per podcast", substring = true)
        tap(hasText("Home"))
        tap(hasContentDescription("Night Trains", substring = true))
        see("Night Trains team")
        // The phone can still be forgetting them.
        waitFor("the older episodes to go") { runCatching { compose.onNode(hasTestTag("show")).performScrollToNode(hasText("20 older episodes")) }.isSuccess }
        assertEquals(0, compose.onAllNodesWithText("Stop 11").fetchSemanticsNodes().size)
        compose.onNode(hasTestTag("show")).performScrollToNode(hasText("Show older episodes"))
        tap(hasText("Show older episodes"))
        waitFor("the older episodes") { runCatching { compose.onNode(hasTestTag("show")).performScrollToNode(hasText("Stop 30")) }.isSuccess }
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
        see("Couldn’t update Gone Quiet")
        tap(hasText("See all"))
        see("Gone Quiet")

        tap(hasContentDescription("More options"))
        tap(hasText("Import subscriptions"))
        see("You already subscribe to every show in that file")
    }

    @Test fun journey8_theWrongFileSaysSo() {
        choosing("Shopping: beans, bread")
        tap(hasText("Import subscriptions"))
        see("That file isn’t a subscription list", substring = true)
    }

    @Test fun journey8_takeYourShowsToAnotherApp() {
        val trains = feeds.host("Night Trains", SampleEpisode("Lisbon", 3))
        subscribe(trains)
        val file = File(ApplicationProvider.getApplicationContext<PodcastsApp>().cacheDir, "export.opml")
        file.writeText("Something much longer than the list, which has to be gone afterwards. ".repeat(50))
        intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(file))))
        // The message covers the end of Settings.
        waitFor("the message to go") { compose.onAllNodesWithText("Subscribed to Night Trains").fetchSemanticsNodes().isEmpty() }
        tap(hasText("Settings"))
        compose.onNode(hasText("Export")).performScrollTo()
        tap(hasText("Export"))
        see("Exported 1 show")
        assertEquals(listOf(ListedShow(trains, "Night Trains")), file.inputStream().use(SubscriptionList::parse))
    }

    /** The journey isn't in the design document. Installing for real would end the test. */
    @Test fun updates_seeANewVersion() {
        see("Your new episodes go here")
        feeds.newVersion = "99.0"
        // Coming back to the app is enough to find it, which puts a dot on the Settings tab.
        app.moveToState(Lifecycle.State.CREATED)
        app.moveToState(Lifecycle.State.RESUMED)
        val updater = ApplicationProvider.getApplicationContext<PodcastsApp>().updater
        waitFor("the new version") {
            compose.waitForIdle()
            updater.state.value.available == "99.0"
        }
        tap(hasText("Settings"))
        compose.onNode(hasText("Podcasts 99.0 is available")).performScrollTo()
        see("Podcasts 99.0 is available")
        see(hasText("Update") and hasClickAction())

        // Tapping the notification leads to the update from anywhere, though it is at the end of Settings.
        compose.onNode(hasText("Downloaded episodes")).performScrollTo()
        tap(hasText("Home"))
        app.onActivity {
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, Intent(MainActivity.SHOW_UPDATE))
        }
        see("Podcasts 99.0 is available")
        see(hasText("Update") and hasClickAction())
    }

    @Test fun journey9_aPaidShowWithAPassword() {
        val link = feeds.hostPrivate("Members Only", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30))
        openLinkBox()
        enter(link)
        see("This feed needs a sign-in", substring = true)
        enter(link.replace("://", "://amy:s3cret@"))
        see("Subscribed to Members Only")
        tap(hasText("Home"))

        // Both streaming and downloading sign in too.
        tap(hasContentDescription("Play Lisbon", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        waitFor("the audio to move") { elapsed() >= 2 }
        tap(inPlayer("Pause"))
        app.close()
        launch()
        tap(hasContentDescription("Download Vienna"))
        see(hasContentDescription("Remove download of Vienna"))
    }

    @Test fun journey10_markEpisodesAsPlayed() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30), SampleEpisode("Oslo", 60)))
        // Undo also puts it back in the queue.
        tap(hasContentDescription("Night Trains", substring = true))
        // On a phone the messages lie over Vienna's buttons.
        waitFor("the message to go") { compose.onAllNodesWithText("Subscribed to Night Trains").fetchSemanticsNodes().isEmpty() }
        tap(hasContentDescription("Add Vienna to queue"))
        see("Added to queue")
        waitFor("the message to go") { compose.onAllNodesWithText("Added to queue").fetchSemanticsNodes().isEmpty() }
        tap(hasContentDescription("Options for Vienna"))
        tap(hasText("Mark as played"))
        see("Marked as played")
        see(hasContentDescription("Play Vienna, Played"))
        see(hasContentDescription("Add Vienna to queue"))
        tap(hasText("Undo"))
        see(hasContentDescription("Remove Vienna from queue"))
        tap(hasContentDescription("Back"))

        // Marking what is playing goes on to the queue, and it stays marked.
        tap(hasContentDescription("Play Lisbon", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        waitFor("the audio to move") { elapsed() >= 2 }
        tap(inPlayer("More options"))
        tap(hasText("Mark as played"))
        see(hasText("Vienna") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(hasContentDescription("Pause", substring = true) and hasAnyAncestor(hasTestTag("mini-player")))
        waitFor("Lisbon to go") { compose.onAllNodesWithText("Lisbon").fetchSemanticsNodes().isEmpty() }

        tap(hasContentDescription("Night Trains", substring = true))
        see("Night Trains team")
        // It keeps its buttons, as in History.
        see(hasContentDescription("Play Lisbon, Played"))
        see(hasContentDescription("Add Lisbon to queue"))
        see(hasContentDescription("Download Lisbon"))
        tap(hasContentDescription("Options for Lisbon"))
        tap(hasText("Mark as unplayed"))
        see(hasContentDescription("Play Lisbon, 10 min"))
        tap(hasText("Undo"))
        see(hasContentDescription("Play Lisbon, Played"))
        tap(hasContentDescription("Options for Lisbon"))
        tap(hasText("Mark as unplayed"))
        see(hasContentDescription("Play Lisbon, 10 min"))
        tap(hasContentDescription("More options"))
        tap(hasText("Mark all as played"))
        see(hasContentDescription("Play Lisbon, Played"))
        see(hasContentDescription("Play Vienna, Played"))
        tap(hasText("Home"))
        see("You’re all caught up")
    }

    @Test fun journey10_fitMoreOnTheScreen() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))
        see("Notes for Lisbon")
        // The message covers the end of Settings.
        waitFor("the message to go") { compose.onAllNodesWithText("Subscribed to Night Trains").fetchSemanticsNodes().isEmpty() }
        tap(hasText("Settings"))
        compose.onNode(hasText("Layout")).performScrollTo()
        tap(hasText("Layout"))
        tap(hasText("Compact"))
        tap(hasText("Home"))
        see("Lisbon")
        compose.onAllNodesWithText("Notes for Lisbon").assertCountEquals(0)

        // What has no button any more is a press away.
        hold("Lisbon")
        tap(hasText("Download"))
        see(hasContentDescription("Downloaded"))
        hold("Lisbon")
        tap(hasText("Remove download"))
        waitFor("the download to go") { compose.onAllNodes(hasContentDescription("Downloaded")).fetchSemanticsNodes().isEmpty() }

        tap(hasContentDescription("Add Lisbon to queue"))
        waitFor("Lisbon to go") { compose.onAllNodesWithText("Lisbon").fetchSemanticsNodes().isEmpty() }
        tap(hasContentDescription("Add Vienna to queue"))
        see("You’re all caught up")
        see("You have 2 episodes in your queue.")
        tap(hasText("Go to queue"))
        waitForOrder("Lisbon", "Vienna")
        hold("Lisbon")
        tap(hasText("Remove from queue"))
        waitForOrder("Vienna")

        // The show's page has its switches as chips.
        tap(hasText("Home"))
        tap(hasContentDescription("Night Trains", substring = true))
        tap(hasContentDescription("Auto queue"))
        see(hasContentDescription("Auto queue") and isSelected())
        tap(hasContentDescription("Play Vienna", substring = true))
        see(hasContentDescription("Pause Vienna", substring = true))
        tap(hasContentDescription("Unsubscribe from Night Trains"))
        see("Unsubscribed from Night Trains")
    }

    @Test fun journey10_unsubscribeFromTheList() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3)))
        tap(hasText("See all"))
        tap(hasContentDescription("Options for Night Trains"))
        tap(hasText("Unsubscribe"))
        see("Unsubscribed from Night Trains")
        see("Your new episodes go here")
        tap(hasText("Undo"))
        see("Night Trains")
    }

    @Test fun journey10_lookBackAtHistory() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))
        for (title in listOf("Vienna", "Lisbon")) {
            tap(hasContentDescription("Play $title", substring = true))
            // History only has what was really heard, and the button says Pause before the sound begins.
            tap(hasText(title) and hasAnyAncestor(hasTestTag("mini-player")))
            waitFor("the audio to move") { elapsed() >= 1 }
            compose.onNode(hasContentDescription("Drag handle")).performSemanticsAction(SemanticsActions.Dismiss)
            waitFor("the player to close") { compose.onAllNodes(hasTestTag("player")).fetchSemanticsNodes().isEmpty() }
        }
        tap(hasContentDescription("Pause Lisbon", substring = true))
        see(hasContentDescription("Play Lisbon", substring = true))

        tap(hasText("Queue"))
        // Nothing moves when you press play: Lisbon joins once you leave it.
        see(inQueue("Play Vienna"))
        compose.onAllNodes(inQueue("Play Lisbon")).assertCountEquals(0)
        see("Today", substring = true)

        // The choice to hide it outlives the app.
        tap(hasText("History"))
        waitFor("history to go") { compose.onAllNodes(inQueue("Play Vienna")).fetchSemanticsNodes().isEmpty() }
        app.close()
        launch()
        tap(hasText("Queue"))
        see("Nothing queued", substring = true)
        compose.onAllNodes(inQueue("Play Vienna")).assertCountEquals(0)
        tap(hasText("History"))
        waitFor("both, the last one first") {
            val rows = compose.onAllNodes(inQueue("Play ")).fetchSemanticsNodes()
            rows.sortedBy { it.positionInRoot.y }.map { it.config[SemanticsProperties.ContentDescription].first().substringBefore(",") } ==
                listOf("Play Lisbon", "Play Vienna")
        }

        // Queueing something again moves it up, and taking it out puts it back.
        tap(hasContentDescription("Add Vienna to queue"))
        waitForOrder("Vienna")
        compose.onAllNodes(inQueue("Play Vienna")).assertCountEquals(1)
        hold("Vienna")
        tap(hasText("Remove from queue"))
        see(hasContentDescription("Add Vienna to queue"))

        tap(hasContentDescription("More options"))
        tap(hasText("Clear history"))
        see("Episodes you play show up here.")
        // Your place survives.
        see(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(hasText("Undo"))
        see(inQueue("Play Vienna"))
    }

    @Test fun journey10_openHistoryBelowALongQueue() {
        val episodes = (1..16).map { SampleEpisode("Stop $it", it * 24L) }
        subscribe(feeds.host("Night Trains", *episodes.toTypedArray()))
        val app = ApplicationProvider.getApplicationContext<PodcastsApp>()
        app.settings.showHistory.set(false)
        runBlocking {
            val ids = app.dao.unplayed().map { it.episode.id }
            ids.dropLast(1).forEach { app.dao.addToQueue(it) }
            app.dao.finishEpisode(ids.last(), System.currentTimeMillis())
        }
        tap(hasText("Queue"))
        waitFor("the queue") { compose.onAllNodes(hasContentDescription("Reorder Stop 1")).fetchSemanticsNodes().isNotEmpty() }
        // It would lie over the end of the list.
        waitFor("the message to go") { compose.onAllNodesWithText("Subscribed to Night Trains").fetchSemanticsNodes().isEmpty() }
        compose.onNode(hasTestTag("queue")).performScrollToNode(hasText("History"))
        compose.onAllNodesWithText("Stop 16").assertCountEquals(0)
        // What opens comes into view by itself.
        tap(hasText("History"))
        see(hasContentDescription("Play Stop 16, Played"))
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
        tap(hasText("See all"))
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

    @Test fun journey1_emptyTheInbox() {
        val episodes = (1..5).map { SampleEpisode("Stop $it", it * 3L) }
        feeds.list("Slow Cooking", SampleEpisode("Beans", 20))
        subscribe(feeds.host("Night Trains", *episodes.toTypedArray()))
        see("Stop 1")
        compose.onNode(hasTestTag("feed")).performScrollToNode(hasText("Stop 3"))
        // Only the latest three come along.
        compose.onAllNodesWithText("Stop 4").assertCountEquals(0)

        compose.onNode(hasTestTag("feed")).performScrollToIndex(0)
        tap(hasContentDescription("Clear inbox"))
        see("You’re all caught up")
        tap(hasText("Undo"))
        see("Stop 1")
        tap(hasContentDescription("Clear inbox"))
        see("You’re all caught up")
        // The queue has nothing to go on with either.
        tap(hasText("Explore podcasts"))
        see("Popular & trending")
        tap(hasText("Home"))

        // They are still on the show's page, unplayed.
        tap(hasContentDescription("Night Trains", substring = true))
        see(hasContentDescription("Play Stop 1, 10 min"))
        tap(hasContentDescription("Back"))

        feeds.host("Night Trains", SampleEpisode("Oslo", 1), *episodes.toTypedArray())
        compose.onNode(hasTestTag("feed")).performTouchInput { swipeDown() }
        see("Oslo")
        compose.onAllNodesWithText("Stop 1").assertCountEquals(0)
    }

    @Test fun journey1_swipeThroughTheInbox() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30), SampleEpisode("Oslo", 60)))
        see("Lisbon")

        // Right moves it to the queue, and Undo brings it back.
        swipeRow("Lisbon", right = true)
        see("Added to queue")
        leavesHome("Lisbon")
        tap(hasText("Undo"))
        see("Notes for Lisbon")
        see(hasContentDescription("Add Lisbon to queue"))
        swipeRow("Lisbon", right = true)
        leavesHome("Lisbon")

        // Left only removes it from the inbox.
        swipeRow("Oslo", right = false)
        see("Removed from inbox")
        leavesHome("Oslo")
        tap(hasText("Undo"))
        see("Notes for Oslo")
        swipeRow("Oslo", right = false)
        leavesHome("Oslo")
        see("Vienna")
        tap(hasText("Queue"))
        waitForOrder("Lisbon")

        // Taking it out of the queue doesn't bring it back.
        hold("Lisbon")
        tap(hasText("Remove from queue"))
        see("Removed from queue")
        tap(hasText("Home"))
        see("Notes for Vienna")
        compose.onAllNodesWithText("Notes for Lisbon").assertCountEquals(0)

        // A short one does nothing.
        swipeRow("Vienna", right = false, by = 40)
        waitFor("Vienna to slide back") { compose.onNode(hasText("Vienna") and hasClickAction()).fetchSemanticsNode().positionInRoot.x == 0f }

        tap(hasContentDescription("Night Trains", substring = true))
        see(hasContentDescription("Play Lisbon, 10 min"))
        compose.onNode(hasTestTag("show")).performScrollToNode(hasContentDescription("Play Oslo, 10 min"))
    }

    private fun leavesHome(title: String) =
        waitFor("$title to go") { compose.onAllNodesWithText("Notes for $title").fetchSemanticsNodes().isEmpty() }

    /** Slowly, so that only the distance counts. */
    private fun swipeRow(title: String, right: Boolean, by: Int = 200) {
        val row = compose.onNode(hasText(title) and hasClickAction() and hasAnyAncestor(hasTestTag("feed")))
        // It can still be sliding back from the last swipe.
        waitFor("$title to be in its place") { row.fetchSemanticsNode().positionInRoot.x == 0f }
        row.performTouchInput {
            val step = by.dp.toPx() / 20 * if (right) 1 else -1
            down(center)
            repeat(20) { moveBy(Offset(step, 0f), delayMillis = 30) }
            // Waits, so that the finger has no speed left.
            repeat(10) { moveBy(Offset.Zero, delayMillis = 30) }
            up()
        }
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

    @Test fun journey2_playFromATimestamp() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3, "(5:00) The border")))
        fun tapTimestamp(line: String) {
            see(line)
            compose.onNode(hasText(line)).performFirstLinkClick()
        }

        // An episode that isn't in the player yet.
        tap(hasText("Lisbon"))
        tapTimestamp("(5:00) The border")
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        waitFor("the audio to start at five minutes") { elapsed() in 300..360 }
        tap(inPlayer("Forward 30 seconds"))
        waitFor("30 seconds to be skipped") { elapsed() >= 330 }
        tap(inPlayer("Pause"))
        see(inPlayer("Play"))
        val stopped = elapsed()

        // The one that is in it, paused further on.
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("player")))
        tapTimestamp("(5:00) The border")
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        see(inPlayer("Pause"))
        waitFor("the audio to go back to five minutes") { elapsed() in 300 until stopped }
        tap(inPlayer("Pause"))
        see(inPlayer("Play"))
    }

    @Test fun journey3_changeTheSpeedAndTheSkips() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3)))
        tap(hasText("Settings"))
        tap(hasText("Skip back"))
        tap(hasText("5 seconds"))
        tap(hasText("Skip forward"))
        tap(hasText("10 seconds"))
        tap(hasText("Home"))

        tap(hasContentDescription("Play Lisbon", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        see(inPlayer("Back 5 seconds"))
        see(inPlayer("Forward 10 seconds"))
        tap(inPlayer("Playback speed, 1.0x"))
        tap(hasText("2.0"))
        tap(hasText("Close"))
        see(inPlayer("Playback speed, 2.0x"))
        // At the old speed this would take longer than the wait.
        waitFor("the audio to move") { elapsed() >= 1 }
        val before = elapsed()
        waitFor("20 seconds to pass in 15") { elapsed() >= before + 20 }
        tap(inPlayer("Pause"))

        // The choice outlives the app, and the dial opens where it was left.
        app.close()
        launch()
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(inPlayer("Playback speed, 2.0x"))
        compose.onNode(hasContentDescription("Playback speed")).performSemanticsAction(SemanticsActions.SetProgress) { turn -> turn(7f) }
        tap(hasText("Close"))
        see(inPlayer("Playback speed, 1.2x"))
    }

    @Test fun journey3_changeTheSpeedAndTrimmingInSettings() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3)))
        tap(hasText("Settings"))
        tap(hasText("Playback speed"))
        tap(hasText("1.5"))
        tap(hasText("Close"))
        see(hasText("Playback speed") and hasText("1.5x"))
        tap(hasText("Trim silence"))
        tap(hasText("Home"))

        // The player has the same choices, and changing them there changes them in Settings.
        tap(hasContentDescription("Play Lisbon", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(inPlayer("Pause"))
        tap(inPlayer("Playback speed, 1.5x"))
        see(hasText("Trim silence") and isOn())
        tap(hasText("2.0"))
        tap(hasText("Trim silence"))
        app.close()
        launch()
        tap(hasText("Settings"))
        see(hasText("Playback speed") and hasText("2.0x"))
        see(hasText("Trim silence") and isOff())
    }

    @Test fun journey3_trimSilence() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3)))
        tap(hasContentDescription("Play Lisbon", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        waitFor("the audio to move") { elapsed() >= 1 }
        tap(inPlayer("Pause"))
        see(inPlayer("Play"))
        val before = elapsed()
        tap(inPlayer("Playback speed, 1.0x"))
        tap(hasText("Trim silence"))
        tap(hasText("Close"))
        val started = System.nanoTime()
        tap(inPlayer("Play"))
        // The sample is mostly silence, so it goes by over three times as fast. Untrimmed audio never gets ahead of the
        // clock. The silent player of simulated Android is soon at the end.
        waitFor("the audio to get 10 seconds ahead of the clock") {
            val waited = (System.nanoTime() - started) / 1_000_000_000
            compose.onAllNodesWithText("You’re all caught up").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasTestTag("elapsed")).fetchSemanticsNodes().any { seconds(it) >= before + waited + 10 }
        }
    }

    @Test fun journey3_seeWhatTrimmingSaves() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3)))
        tap(hasContentDescription("Play Lisbon", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(inPlayer("Pause"))
        tap(inPlayer("Playback speed, 1.0x"))
        see("Download this episode to see how much it saves")
        app.close()
        launch()
        tap(hasContentDescription("Download Lisbon"))
        see(hasContentDescription("Remove download of Lisbon"))

        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(inPlayer("Playback speed, 1.0x"))
        // On an emulator this decodes the whole sample, which can take a while on a slow one.
        waitFor("the measuring to finish", 120_000) {
            compose.onAllNodesWithText("Trim silence").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("Measuring the time saved", substring = true).fetchSemanticsNodes().isEmpty()
        }
        see("Would save 7 min on this episode")
        tap(hasText("Trim silence"))
        see("Saves 7 min on this episode")
        tap(hasText("2.0") and hasClickAction())
        see("Saves 4 min on this episode")
        app.close()
        launch()
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(inPlayer("Playback speed, 2.0x"))
        see("Saves 4 min on this episode")
    }

    @Test fun journey3_fallAsleep() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))
        tap(hasContentDescription("Add Vienna to queue"))
        tap(hasContentDescription("Play Lisbon", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        tap(inPlayer("Sleep timer"))
        tap(hasText("Start"))
        see(inPlayer("Sleep timer, 30 min"))
        tap(inPlayer("Sleep timer, 30 min"))
        tap(hasText("Turn off"))
        see(inPlayer("Sleep timer"))

        tap(inPlayer("Sleep timer"))
        tap(hasText("End of episode"))
        see(inPlayer("Sleep timer, End"))
        skipToTheEndOf("Lisbon")
        // The queue waits for you, and the timer has done its job.
        waitFor("the timer to clear") {
            compose.onAllNodes(hasContentDescription("Sleep timer, End")).fetchSemanticsNodes().isEmpty()
        }
        tap(hasText("Queue"))
        waitForOrder("Vienna")
        compose.onAllNodes(hasContentDescription("Pause", substring = true)).assertCountEquals(0)
        see(hasText("Vienna") and hasAnyAncestor(hasTestTag("mini-player")))
    }

    @Test fun journey4_playFromTheMiddleOfTheQueue() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30), SampleEpisode("Oslo", 60)))
        runBlocking {
            val app = ApplicationProvider.getApplicationContext<PodcastsApp>()
            app.dao.unplayed().forEach { app.dao.addToQueue(it.episode.id) }
        }
        tap(hasText("Queue"))
        waitForOrder("Lisbon", "Vienna", "Oslo")
        tap(inQueue("Play Vienna"))
        see(inQueue("Pause Vienna"))
        waitForOrder("Lisbon", "Vienna", "Oslo")

        // It moves like any other, and keeps playing.
        compose.onNode(hasContentDescription("Reorder Vienna")).performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, 20.dp.toPx())) }
            up()
        }
        waitForOrder("Lisbon", "Oslo", "Vienna")
        see(inQueue("Pause Vienna"))

        // Out of the queue too, and then the queue goes on from its top.
        hold("Vienna")
        tap(hasText("Remove from queue"))
        waitForOrder("Lisbon", "Oslo")
        see(hasText("Vienna") and hasAnyAncestor(hasTestTag("mini-player")))
        skipToTheEndOf("Vienna")
        see(hasText("Lisbon") and hasAnyAncestor(hasTestTag("player")))
    }

    @Test fun journey4_lineUpWhatPlaysNext() {
        feeds.list("Slow Cooking", SampleEpisode("Beans", 20))
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30), SampleEpisode("Oslo", 60)))
        tap(hasContentDescription("Add Vienna to queue"))
        see("Added to queue")
        // From the show's page, and from a show that you don't subscribe to.
        tap(hasContentDescription("Night Trains", substring = true))
        see("Night Trains team")
        // The message lies over the bottom of the list, where Oslo is.
        waitFor("the message to go") { compose.onAllNodesWithText("Added to queue").fetchSemanticsNodes().isEmpty() }
        compose.onNode(hasTestTag("show")).performScrollToNode(hasContentDescription("Add Oslo to queue"))
        tap(hasContentDescription("Add Oslo to queue"))
        tap(hasText("Explore"))
        see("Popular & trending")
        compose.onNode(hasTestTag("explore")).performScrollToNode(hasContentDescription("Add Beans to queue"))
        tap(hasContentDescription("Add Beans to queue"))
        see(hasContentDescription("Remove Beans from queue"))

        tap(hasText("Queue"))
        waitForOrder("Vienna", "Oslo", "Beans")
        compose.onNode(hasContentDescription("Reorder Beans")).performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, -20.dp.toPx())) }
            up()
        }
        waitForOrder("Beans", "Vienna", "Oslo")
        hold("Vienna")
        tap(hasText("Remove from queue"))
        see("Removed from queue")
        waitForOrder("Beans", "Oslo")
        tap(hasText("Undo"))
        waitForOrder("Beans", "Vienna", "Oslo")

        // An episode from outside the queue ends, and the queue takes over.
        tap(hasText("Home"))
        tap(hasContentDescription("Play Lisbon", substring = true))
        skipToTheEndOf("Lisbon")
        see(hasText("Beans") and hasAnyAncestor(hasTestTag("player")))
        see(inPlayer("Pause"))
        skipToTheEndOf("Beans")
        see(hasText("Vienna") and hasAnyAncestor(hasTestTag("player")))
        tap(inPlayer("Pause"))
        tap(inPlayer("Queue"))
        see(inQueue("Play Vienna"))
        waitForOrder("Vienna", "Oslo")
        // What you finished is further down.
        compose.onNode(hasTestTag("queue")).performScrollToNode(hasContentDescription("Play Lisbon, Played"))
        see(hasContentDescription("Play Lisbon, Played"))
        compose.onNode(hasTestTag("queue")).performScrollToIndex(0)

        tap(hasContentDescription("More options"))
        tap(hasText("Clear queue"))
        see("Nothing queued", substring = true)
        tap(hasText("Undo"))
        waitForOrder("Vienna", "Oslo")
    }

    @Test fun journey5_listenOffline() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))
        tap(hasContentDescription("Download Lisbon"))
        see(hasContentDescription("Remove download of Lisbon"))
        feeds.audioOffline = true

        // Close the app completely and come back without a connection.
        app.close()
        launch()
        tap(hasText("Settings"))
        see("1 episode · ", substring = true)
        tap(hasText("Downloaded episodes"))
        // Rows here only have a bin, and playing is on the episode's page.
        see("Night Trains · ", substring = true)
        compose.onAllNodes(hasContentDescription("Play Lisbon", substring = true)).assertCountEquals(0)
        tap(hasText("Lisbon"))
        tap(hasContentDescription("Play Lisbon", substring = true))
        see(hasContentDescription("Pause Lisbon", substring = true))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        waitFor("the audio to move") { elapsed() >= 2 }
        tap(inPlayer("Pause"))
        see(inPlayer("Play"))
        app.close()
        launch()

        tap(hasContentDescription("Remove download of Lisbon"))
        see("Removed 1 download")
        see(hasContentDescription("Download Lisbon"))
        tap(hasText("Undo"))
        see(hasContentDescription("Remove download of Lisbon"))
        tap(hasText("Settings"))
        see("1 episode · ", substring = true)
        tap(hasText("Downloaded episodes"))
        tap(hasContentDescription("More options"))
        tap(hasText("Remove all"))
        see("No downloads")
    }

    @Test fun journey5_loseTheConnectionWhileListening() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))
        // It streams at first, and is downloaded in the meantime.
        tap(hasContentDescription("Play Lisbon", substring = true))
        see(hasContentDescription("Pause Lisbon", substring = true))
        tap(hasContentDescription("Download Lisbon"))
        see(hasContentDescription("Remove download of Lisbon"))
        tap(hasText("Lisbon") and hasAnyAncestor(hasTestTag("mini-player")))
        waitFor("the audio to move") { elapsed() >= 1 }
        feeds.audioOffline = true

        // Further than the stream had loaded.
        compose.onNode(hasContentDescription("Position")).performSemanticsAction(SemanticsActions.SetProgress) { seek -> seek(0.5f) }
        waitFor("the download to take over", atMostMs = 30_000) { elapsed() >= 302 }
        see(inPlayer("Pause"))
    }

    @Test fun journey5_tidyDownloadsInTheCompactLayout() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 3), SampleEpisode("Vienna", 30)))
        listOf("Lisbon", "Vienna").forEach {
            tap(hasContentDescription("Download $it"))
            see(hasContentDescription("Remove download of $it"))
        }
        // The message covers the end of Settings.
        waitFor("the message to go") { compose.onAllNodesWithText("Subscribed to Night Trains").fetchSemanticsNodes().isEmpty() }
        tap(hasText("Settings"))
        compose.onNode(hasText("Layout")).performScrollTo()
        tap(hasText("Layout"))
        tap(hasText("Compact"))
        compose.onNode(hasText("Downloaded episodes")).performScrollTo()
        tap(hasText("Downloaded episodes"))
        see("Vienna")
        // What has no button is a press away.
        compose.onAllNodes(hasContentDescription("Add Vienna to queue")).assertCountEquals(0)
        hold("Vienna")
        tap(hasText("Add to queue"))
        tap(hasContentDescription("Remove download of Lisbon"))
        see("Removed 1 download")
        waitFor("the row to go") { compose.onAllNodesWithText("Lisbon").fetchSemanticsNodes().isEmpty() }
        tap(hasText("Undo"))
        see("Lisbon")
        tap(hasText("Queue"))
        waitForOrder("Vienna")
    }

    @Test fun journey5_newEpisodesDownloadThemselves() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 30)))
        tap(hasText("Settings"))
        see("After 24 hours")
        tap(hasText("Auto Downloading"))
        tap(hasText("Only on Wi-Fi", substring = true))
        tap(hasText("Night Trains"))
        tap(hasContentDescription("Back"))
        see("On for 1 of 1 podcast")
        tap(hasText("Home"))
        see(hasContentDescription("Download Lisbon"))

        feeds.host("Night Trains", SampleEpisode("Oslo", 1), SampleEpisode("Lisbon", 30))
        compose.onNode(hasTestTag("feed")).performTouchInput { swipeDown() }
        see(hasContentDescription("Remove download of Oslo"))
        see(hasContentDescription("Download Lisbon"))
    }

    @Test fun journey5_newEpisodesOfEveryShowDownloadThemselves() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 30)))
        tap(hasText("Settings"))
        tap(hasText("Auto Downloading"))
        tap(hasText("Only on Wi-Fi", substring = true))
        tap(hasText("Auto download new episodes"))
        see(hasText("Night Trains") and isOn() and isNotEnabled())
        tap(hasContentDescription("Back"))
        see("On for all podcasts")
        tap(hasText("Home"))
        feeds.host("Night Trains", SampleEpisode("Oslo", 1), SampleEpisode("Lisbon", 30))
        compose.onNode(hasTestTag("feed")).performTouchInput { swipeDown() }
        see(hasContentDescription("Remove download of Oslo"))

        // The show's page says why its own switch can't be used, and its own choice comes back afterwards.
        tap(hasContentDescription("Night Trains", substring = true))
        see(hasText("Auto download new episodes") and hasText("On for all podcasts in Settings") and isOn() and isNotEnabled())
        tap(hasContentDescription("Back"))
        tap(hasText("Settings"))
        tap(hasText("Auto Downloading"))
        tap(hasText("Auto download new episodes"))
        see(hasText("Night Trains") and isOff() and isEnabled())
    }

    @Test fun journey4_newEpisodesQueueAndDownloadThemselves() {
        subscribe(feeds.host("Night Trains", SampleEpisode("Lisbon", 30), SampleEpisode("Vienna", 60)))
        tap(hasContentDescription("Add Vienna to queue"))
        tap(hasText("Settings"))
        tap(hasText("Auto Downloading"))
        tap(hasText("Only on Wi-Fi", substring = true))
        // What is queued already downloads too.
        tap(hasText("Auto download episodes in your queue"))
        tap(hasContentDescription("Back"))
        see("On for your queue")
        tap(hasText("Home"))
        tap(hasContentDescription("Night Trains", substring = true))
        see(hasContentDescription("Remove download of Vienna"))
        tap(hasText("Auto queue new episodes"))
        see(hasText("Auto queue new episodes") and isOn())
        tap(hasContentDescription("Back"))
        feeds.host("Night Trains", SampleEpisode("Oslo", 1), SampleEpisode("Rome", 2), SampleEpisode("Lisbon", 30), SampleEpisode("Vienna", 60))
        compose.onNode(hasTestTag("feed")).performTouchInput { swipeDown() }
        // They go to the queue instead of the inbox.
        tap(hasText("Queue"))
        waitForOrder("Vienna", "Rome", "Oslo")
        see(hasContentDescription("Remove download of Oslo"))
        tap(hasText("Home"))
        see(hasContentDescription("Download Lisbon"))
        compose.onAllNodesWithText("Oslo").assertCountEquals(0)

        // Changing your mind about queueing by hand also takes back the download.
        tap(hasContentDescription("Add Lisbon to queue"))
        see("Added to queue")
        tap(hasText("Undo"))
        see(hasContentDescription("Download Lisbon"))

        tap(hasText("Queue"))
        waitForOrder("Vienna", "Rome", "Oslo")
    }

    /** Opens the player if need be, and drags the bar to just before the end. */
    private fun skipToTheEndOf(title: String) {
        see(hasText(title) and hasAnyAncestor(hasTestTag("mini-player")))
        if (compose.onAllNodes(hasTestTag("player")).fetchSemanticsNodes().isEmpty()) {
            tap(hasText(title) and hasAnyAncestor(hasTestTag("mini-player")))
        }
        see(hasText(title) and hasAnyAncestor(hasTestTag("player")))
        waitFor("the audio to move") { elapsed() >= 1 }
        compose.onNode(hasContentDescription("Position")).performSemanticsAction(SemanticsActions.SetProgress) { seek -> seek(0.997f) }
    }

    /** The queue shows exactly these, top to bottom. */
    private fun waitForOrder(vararg titles: String) = waitFor("the queue to be ${titles.toList()}") {
        val handles = compose.onAllNodes(hasContentDescription("Reorder", substring = true)).fetchSemanticsNodes()
        handles.sortedBy { it.positionInRoot.y }.map { it.config[SemanticsProperties.ContentDescription].first() } ==
            titles.map { "Reorder $it" }
    }

    private fun subscribe(link: String) {
        openLinkBox()
        enter(link)
        waitFor("the dialog to close") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
        tap(hasText("Home"))
        see("See all")
    }

    private fun openLinkBox() {
        tap(hasText("Home"))
        waitFor("Home") { listOf("See all", "Find shows").any { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } }
        if (compose.onAllNodesWithText("See all").fetchSemanticsNodes().isNotEmpty()) {
            tap(hasText("See all"))
            tap(hasContentDescription("Add by RSS link"))
        } else {
            tap(hasText("Add by RSS link"))
        }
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

    /** A button of a row on the Queue tab, by how its label starts. The mini player has some of the same. */
    private fun inQueue(label: String) = hasContentDescription(label, substring = true) and hasAnyAncestor(hasTestTag("queue"))

    /** What the player's clock says, in seconds. */
    private fun elapsed(): Int {
        see(hasTestTag("elapsed"))
        return seconds(compose.onNode(hasTestTag("elapsed")).fetchSemanticsNode())
    }

    private fun seconds(clock: SemanticsNode) = clock.config[SemanticsProperties.Text].single().text
        .split(":").fold(0) { total, part -> total * 60 + part.toInt() }

    private fun see(text: String, substring: Boolean = false) = see(hasText(text, substring = substring))

    private fun see(what: SemanticsMatcher) {
        waitFor(what.description) { compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(what)[0].assertIsDisplayed()
    }

    private fun tap(what: SemanticsMatcher) {
        see(what)
        compose.onAllNodes(what)[0].performClick()
    }

    private fun hold(title: String) {
        see(title)
        compose.onAllNodes(hasText(title))[0].performTouchInput { longClick() }
    }

    private fun waitFor(what: String, atMostMs: Long = 15_000, condition: () -> Boolean) = compose.waitUntil(what, atMostMs, condition)
}

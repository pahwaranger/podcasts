package io.github.pahwaranger.podcasts.ui

import android.os.Looper
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.test.FakeImageLoaderEngine
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.pahwaranger.podcasts.Covers
import io.github.pahwaranger.podcasts.Layout
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.ALL_EPISODES
import io.github.pahwaranger.podcasts.data.Contents
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.PlayedState
import io.github.pahwaranger.podcasts.data.Refreshed
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.feed.ListedShow
import io.github.pahwaranger.podcasts.playback.PlaybackState
import io.github.pahwaranger.podcasts.playback.Speaker
import io.github.pahwaranger.podcasts.releases
import io.github.pahwaranger.podcasts.watch.Peer
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Compares the real screens with the saved pictures in src/test/screenshots. */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    private val server = MockWebServer()
    private lateinit var model: PodcastsViewModel
    private lateinit var explore: ExploreViewModel
    private var longChart = false
    /** Holds back the feed of The Patient Garden until the test lets go. */
    private val gardenFeedGate = CountDownLatch(1)
    private var gardenFeedWaits = false
    @Volatile private var gardenFeedFails = false
    @Volatile private var gardenFeedRequests = 0
    private var notes: String? = null
    private var newest = "1.0"
    /** Shows whose feeds can be read. They have no episodes. */
    private var reachable = emptySet<String>()

    @Before fun startDirectory() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request)
        }
        server.start()
        app.directoryUrl = server.url("/").toString()
        app.releasesUrl = server.url("/releases").toString()
    }

    @After fun stopDirectory() {
        gardenFeedGate.countDown()
        server.close()
    }

    /** The sample shows hardly take up anything. */
    @Before fun startDatabaseSize() { app.databaseBytes = 6_200_000 }

    @Before fun startArtwork() = paintArtwork()

    /** Covers have no [size] of their own unless something needs them as bitmaps, as the watch does. */
    @OptIn(DelicateCoilApi::class)
    private fun paintArtwork(size: Int = -1) {
        val engine = FakeImageLoaderEngine.Builder().apply {
            (covers + episodeCovers).forEach { (name, color) -> intercept("https://example.com/$name.png", ColorImage(color.toArgb(), size, size)) }
        }.build()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).components { add(engine) }.build())
    }

    @Test fun emptyHome() = shoot("home-empty", waitFor = "Find shows")

    @Test fun homeLight() { subscribe(); shoot("home-light", waitFor = "Subscriptions") }

    /** Market Morning has no covers for its episodes, so it keeps the show's. */
    @Test fun homeEpisodeCovers() { episodeCovers(); shoot("home-episode-covers", waitFor = "Subscriptions") }

    @Test fun queueEpisodeCovers() { episodeCovers(); shoot("queue-episode-covers", waitFor = "Subscriptions") { openQueue() } }

    @Test fun exploreEpisodeCovers() { episodeCovers(); shoot("explore-episode-covers") { openExplore() } }

    @Test fun homeDark() { subscribe(); shoot("home-dark", dark = true, waitFor = "Subscriptions") }

    @Test fun homeLargeText() { subscribe(); shoot("home-large-text", waitFor = "Subscriptions", fontScale = 1.5f) }

    @Test fun subscriptions() { subscribe(); shoot("subscriptions", waitFor = "Subscriptions") { click("See all") } }

    @Test fun addByRss() { subscribe(); shoot("add-by-rss", waitFor = "Subscriptions") { click("See all"); press("Add by RSS link") } }

    @Test fun explore() { subscribe("tides"); shoot("explore") { openExplore() } }

    @Test fun exploreDark() { subscribe("tides"); shoot("explore-dark", dark = true) { openExplore() } }

    @Test fun search() = shoot("search") { search("the") }

    @Test fun exploreRefreshing() { subscribe("tides"); shoot("explore-refreshing") { openExplore(); explore.refreshing.value = true } }

    /** One of the two popular episodes is played, so Explore leaves it out. */
    @Test fun explorePlayed() {
        subscribe("tides")
        hear()
        shoot("explore-played") {
            openExplore()
            await("The night the presses stopped")
            // What you played comes from the database, which can take longer than the chart.
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("What the soil remembers")).fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test fun popular() = shoot("popular") { longChart = true; openExplore(); click("See more"); await("Penny Lane Audio") }

    @Test fun popularDark() = shoot("popular-dark", dark = true) { longChart = true; openExplore(); click("See more"); await("Penny Lane Audio") }

    @Test fun searchPlayed() { hear(); shoot("search-played") { search("the"); awaitDone() } }

    @Test fun searchPlayedCompact() { compact("tides"); hear(); shoot("search-played-compact") { search("the"); awaitDone() } }

    @Test fun searchNothingFound() = shoot("search-nothing-found") { search("zebra") }

    @Test fun showPage() = shoot("show") { search("the"); clickFirst("The Patient Garden"); await("Garden Press") }

    @Test fun showPageSubscribed() { subscribe(); shoot("show-subscribed", waitFor = "Subscriptions") { openShow() } }

    @Test fun showPageAutomatic() {
        subscribe()
        shoot("show-automatic", waitFor = "Subscriptions") {
            app.settings.autoDownloadAll.set(true)
            openShow()
            click("Auto queue new episodes")
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("Auto queue new episodes") and isOn()).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test fun showPagePlayed() {
        subscribe()
        markPlayed("Who owns")
        // Nothing else is new, so the show has no dot.
        shoot("show-played", waitFor = "Subscriptions") { press("Tides"); await("Harbour Institute") }
    }

    @Test fun showPageLargeText() { subscribe(); shoot("show-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { openShow() } }

    @Test fun episodePage() { subscribe(); shoot("episode", waitFor = "Subscriptions") { openEpisode() } }

    @Test fun episodeFormatting() { notes = formattedNotes; subscribe(); shoot("episode-formatting", waitFor = "Subscriptions") { openEpisode() } }

    @Test fun episodeFormattingLargeText() {
        notes = formattedNotes
        subscribe()
        shoot("episode-formatting-large-text", waitFor = "Subscriptions", fontScale = 1.5f) {
            openEpisode()
            compose.onNodeWithTag("episode").performTouchInput { swipeUp() }
            compose.waitForIdle()
        }
    }

    @Test fun episodeTimestamps() { notes = timestampNotes; subscribe(); shoot("episode-timestamps", waitFor = "Subscriptions") { openEpisode() } }

    /** Its podcast isn't stored yet, and the feed is still on its way. */
    private fun openFromExplore() { gardenFeedWaits = true; openExplore(); click("What the soil remembers"); awaitOnPage("Garden Press") }

    private fun awaitOnPage(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasText(text, substring = true) and hasAnyAncestor(hasTestTag("episode"))).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun episodeLoading() = shoot("episode-loading") { openFromExplore() }

    @Test fun episodeLoadingDark() = shoot("episode-loading-dark", dark = true) { openFromExplore() }

    @Test fun episodeLoadingLargeText() = shoot("episode-loading-large-text", fontScale = 1.5f) { openFromExplore() }

    /** What you tap while the page loads happens once it has, and only then is the episode stored. */
    @Test fun episodeLoads() {
        show()
        gardenNotes = "A gardener digs. &lt;p&gt;Read the whole story.&lt;/p&gt;"
        openFromExplore()
        compose.onNode(hasContentDescription("Add What the soil remembers to queue") and hasAnyAncestor(hasTestTag("episode"))).performClick()
        assertEquals(emptyList<Any>(), runBlocking { app.dao.queue().first() })
        gardenFeedGate.countDown()
        awaitOnPage("Read the whole story.")
        compose.waitUntil(10_000) { compose.waitForIdle(); runBlocking { app.dao.queue().first() }.any { it.episode.title == "What the soil remembers" } }
        assertEquals("The page and the button share one request", 1, gardenFeedRequests)
    }

    @Test fun episodeFailsToLoad() {
        show()
        gardenFeedFails = true
        openFromExplore()
        gardenFeedGate.countDown()
        awaitOnPage("Try again")
        gardenFeedFails = false
        gardenNotes = "A gardener digs. &lt;p&gt;Read the whole story.&lt;/p&gt;"
        click("Try again")
        awaitOnPage("Read the whole story.")
    }

    /** It isn't on Home, so its notes aren't stored, and its feed can't be reached. */
    @Test fun episodeWithoutConnection() {
        subscribe()
        shoot("episode-offline", waitFor = "Subscriptions") { openShow(); click("Forty words for fog"); await("Try again") }
    }

    @Test fun episodePageDark() { subscribe(); shoot("episode-dark", dark = true, waitFor = "Subscriptions") { openEpisode() } }

    @Test fun importOffer() = shoot("import", waitFor = "Find shows") {
        val shows = titles.map { (name, title) -> ListedShow("https://example.com/$name", title) } +
            listOf(ListedShow("https://example.com/x", "Loose Ends"), ListedShow("https://example.com/y", "Second Serve"))
        model.importOffer.value = ImportOffer("podcasts.opml", shows)
        compose.waitForIdle()
    }

    @Test fun playerLight() { subscribe(); shoot("player-light", waitFor = "Subscriptions") { openPlayer() } }

    @Test fun playerDark() { subscribe(); shoot("player-dark", dark = true, waitFor = "Subscriptions") { openPlayer() } }

    @Test fun playerDownloading() { subscribe(); shoot("player-downloading", waitFor = "Subscriptions") { downloading(); openPlayer() } }

    @Test fun playerDownloadingDark() { subscribe(); shoot("player-downloading-dark", dark = true, waitFor = "Subscriptions") { downloading(); openPlayer() } }

    @Test fun queue() { subscribe(); shoot("queue", waitFor = "Subscriptions") { openQueue() } }

    @Test fun queueDark() { subscribe(); shoot("queue-dark", dark = true, waitFor = "Subscriptions") { openQueue() } }

    @Test fun queueLargeText() { subscribe(); shoot("queue-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { openQueue() } }

    @Test fun queuePlaying() { subscribe(); shoot("queue-playing", waitFor = "Subscriptions") { openQueue(); play() } }

    @Test fun queueMidDrag() {
        subscribe()
        shoot("queue-dragging", waitFor = "Subscriptions") {
            openQueue()
            compose.onNode(hasContentDescription("Reorder Why your bread costs more")).performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(0f, 9.dp.toPx())) }
            }
        }
    }

    @Test fun queueEmpty() {
        subscribe("press")
        shoot("queue-empty", waitFor = "Subscriptions") {
            click("Queue")
            // The history can come after the rest.
            await("Episodes you play show up here.")
        }
    }

    @Test fun downloads() { subscribe(); shoot("downloads", waitFor = "Subscriptions") { openDownloads() } }

    @Test fun downloadsDark() { subscribe(); shoot("downloads-dark", dark = true, waitFor = "Subscriptions") { openDownloads() } }

    @Test fun downloadsLargeText() { subscribe(); shoot("downloads-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { openDownloads() } }

    @Test fun downloadsNearlyFull() { nearlyFull(); subscribe(); shoot("downloads-nearly-full", waitFor = "Subscriptions") { openDownloads() } }

    @Test fun downloadsEpisodeMenu() {
        subscribe()
        shoot("downloads-episode-menu", waitFor = "Subscriptions") {
            openDownloads()
            compose.onNode(hasText("Who owns the beach?")).performTouchInput { longClick() }
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("Try the download again")).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun downloadsMenu() { subscribe(); shoot("downloads-menu", waitFor = "Subscriptions") { openDownloads(); press("More options") } }

    @Test fun settings() { subscribe(); shoot("settings", waitFor = "Subscriptions") { autoDownload("tides", "orbit"); click("Settings"); await("0 episodes · 41 GB free on this phone") } }

    @Test fun settingsNearlyFull() {
        nearlyFull()
        subscribe()
        shoot("settings-nearly-full", waitFor = "Subscriptions") {
            openDownloads()
            press("Back")
            await("2 episodes · 64 MB · 1.8 GB free on this phone")
        }
    }

    @Test fun settingsSpeed() { subscribe(); shoot("settings-speed", waitFor = "Subscriptions") { openSpeedSetting() } }

    @Test fun settingsSpeedDark() { subscribe(); shoot("settings-speed-dark", dark = true, waitFor = "Subscriptions") { openSpeedSetting() } }

    @Test fun settingsSpeedLargeText() {
        subscribe()
        shoot("settings-speed-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { openSpeedSetting() }
    }

    @Test fun settingsWatch() {
        paintArtwork(size = 400)
        subscribe()
        app.wire.peer.value = Peer.NEAR
        shoot("settings-watch", waitFor = "Subscriptions") { click("Settings"); await("0 episodes · 41 GB free on this phone"); compose.onNode(hasText("Next 5")).performScrollTo() }
    }

    @Test fun settingsUpdateHint() {
        subscribe()
        newest = "1.1"
        shoot("settings-update-hint", waitFor = "Subscriptions") { click("Settings"); await("Update available"); await("0 episodes · 41 GB free on this phone") }
    }

    /** Gets there by tapping the hint at the top. */
    @Test fun settingsUpdate() {
        subscribe()
        newest = "1.1"
        shoot("settings-update", waitFor = "Subscriptions") {
            click("Settings")
            await("You have 1.0")
            await(AUTO_SIZE)
            click("Update available")
            compose.onNode(hasText(AUTO_SIZE)).assertIsDisplayed()
        }
    }

    @Test fun about() {
        subscribe()
        shoot("about", waitFor = "Subscriptions") {
            click("Settings")
            await("You have the latest version")
            await(AUTO_SIZE)
            compose.onNode(hasText(AUTO_SIZE)).performScrollTo()
        }
    }

    @Test fun databaseSize() { subscribe(); shoot("database-size", waitFor = "Subscriptions") { openDatabaseSize(AUTO_SIZE) } }

    @Test fun databaseSizeLimited() { limited(); shoot("database-size-limited", waitFor = "Subscriptions") { openDatabaseSize(LIMITED_SIZE) } }

    @Test fun databaseSizeDark() { limited(); shoot("database-size-dark", dark = true, waitFor = "Subscriptions") { openDatabaseSize(LIMITED_SIZE) } }

    @Test fun databaseSizeLargeText() {
        limited()
        shoot("database-size-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { openDatabaseSize(LIMITED_SIZE) }
    }

    @Test fun databaseSizeChosen() {
        backCatalogues(limit = 200, megabytes = 9.4)
        app.settings.autoEpisodeLimit.set(false)
        app.settings.episodeLimit.set(200)
        shoot("database-size-chosen", waitFor = "Subscriptions") { openDatabaseSize("9.4 MB of 25 MB · up to 200 episodes per podcast") }
    }

    @Test fun databaseSizeTooBig() {
        backCatalogues(limit = ALL_EPISODES, megabytes = 31.0)
        app.settings.autoEpisodeLimit.set(false)
        shoot("database-size-too-big", waitFor = "Subscriptions") { openDatabaseSize("31 MB of 25 MB · every episode kept") }
    }

    @Test fun databaseSizeConfirm() { fullyStored(); shoot("database-size-confirm", waitFor = "Subscriptions") { chooseFewer() } }

    @Test fun databaseSizeConfirmDark() { fullyStored(); shoot("database-size-confirm-dark", dark = true, waitFor = "Subscriptions") { chooseFewer() } }

    @Test fun databaseSizeConfirmLargeText() {
        fullyStored()
        shoot("database-size-confirm-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { chooseFewer() }
    }

    private fun fullyStored() = runBlocking {
        subscribe()
        val older = mapOf("Tides" to 2_359, "Market Morning" to 1_203, "Low Orbit" to 612)
        app.dao.allShows().forEach { show ->
            app.dao.insertEpisodes(
                List(older[show.title] ?: 0) { Episode(0, show.id, "$it", "Number $it", "", "An older one. ".repeat(35), "https://example.com/$it.mp3", it.toLong(), null, inInbox = false) },
            )
        }
        app.databaseBytes = 4_400_000
        app.settings.autoEpisodeLimit.set(false)
    }

    /** 300 is the twelfth step. */
    private fun chooseFewer() {
        openDatabaseSize("4.4 MB of 25 MB · every episode kept")
        compose.onNode(hasContentDescription("Newest episodes per podcast")).performSemanticsAction(SemanticsActions.SetProgress) { it(11f) }
        await("Delete 3,279 older episodes?")
    }

    /** As in a database so full that Auto had to choose 600. */
    private fun limited() {
        backCatalogues(limit = 600, megabytes = 23.4)
        app.settings.foundEpisodeLimit.set(600)
    }

    private fun backCatalogues(limit: Int, megabytes: Double) = runBlocking {
        subscribe()
        val left = mapOf("Tides" to 2_359, "Market Morning" to 1_203, "Low Orbit" to 612, "Stop Press" to 88)
        app.dao.allShows().forEach { app.dao.setLeftOut(it.id, left[it.title] ?: 0) }
        // The sample shows have only their first few episodes, so the rest of the size is made up.
        app.databaseBytes = (megabytes * 1_000_000).toLong() - Contents(app.dao.stock().first(), 0).bytes(limit)
    }

    private fun openDatabaseSize(says: String) {
        click("Settings")
        await(says)
        compose.onNode(hasText(says)).performScrollTo()
        click("Database size")
        await("Episodes to keep")
    }

    /** At the end of a long list. */
    @Test fun showPageOlder() {
        limited()
        shoot("show-older", waitFor = "Subscriptions") {
            openShow()
            compose.onNodeWithTag("show").performScrollToNode(hasText("Show older episodes"))
            compose.onNodeWithTag("show").performTouchInput { swipeUp() }
            compose.waitForIdle()
        }
    }

    @Test fun autoDownloading() {
        subscribe()
        shoot("auto-downloading", waitFor = "Subscriptions") { autoDownload("tides", "orbit"); click("Settings"); click("Auto Downloading") }
    }

    @Test fun autoDownloadingAll() {
        subscribe()
        shoot("auto-downloading-all", waitFor = "Subscriptions") {
            autoDownload("tides", "orbit")
            click("Settings")
            click("Auto Downloading")
            click("Auto download new episodes")
            click("Auto download episodes in your queue")
        }
    }

    @Test fun backSwipe() {
        subscribe()
        shoot("back-swipe", waitFor = "Subscriptions") {
            autoDownload("tides", "orbit"); click("Settings"); await("0 episodes · 41 GB free on this phone"); click("Auto Downloading"); swipeBack()
        }
    }

    @Test fun backSwipeDark() {
        subscribe()
        shoot("back-swipe-dark", dark = true, waitFor = "Subscriptions") { openEpisode(); swipeBack(BackEventCompat.EDGE_LEFT) }
    }

    @Test fun tabSwitch() {
        subscribe()
        shoot("tab-switch", waitFor = "Subscriptions") {
            openQueue()
            compose.mainClock.autoAdvance = false
            compose.onNode(hasText("Home")).performClick()
            compose.mainClock.advanceTimeBy(150)
        }
    }

    @Test fun history() { subscribe(); shoot("history", waitFor = "Subscriptions") { openHistory() } }

    @Test fun historyDark() { subscribe(); shoot("history-dark", dark = true, waitFor = "Subscriptions") { openHistory() } }

    @Test fun historyHidden() { subscribe(); shoot("history-hidden", waitFor = "Subscriptions") { openHistory(); click("History") } }

    @Test fun episodeMenu() { subscribe(); shoot("episode-menu", waitFor = "Subscriptions") { openEpisodeMenu() } }

    @Test fun episodeMenuDark() { subscribe(); shoot("episode-menu-dark", dark = true, waitFor = "Subscriptions") { openEpisodeMenu() } }

    @Test fun showMenu() {
        subscribe()
        shoot("show-menu", waitFor = "Subscriptions") { click("See all"); press("Options for Tides"); await("Mark all as played") }
    }

    @Test fun speed() { subscribe(); shoot("speed", waitFor = "Subscriptions") { openSpeed() } }

    @Test fun speedDark() { subscribe(); shoot("speed-dark", dark = true, waitFor = "Subscriptions") { openSpeed() } }

    @Test fun speedLargeText() { subscribe(); shoot("speed-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { openSpeed() } }

    @Test fun speedSaves() { subscribe(); shoot("speed-saves", waitFor = "Subscriptions") { measured(); openSpeed(); await("Saves 5 min on this episode") } }

    @Test fun speedMeasuring() {
        subscribe()
        shoot("speed-measuring", waitFor = "Subscriptions") {
            val id = id("The lighthouse")
            runBlocking { app.dao.saveDownloads(listOf(Download(id, DownloadState.DONE, addedAt = 1))) }
            app.downloads.measuring.value = mapOf(id to 0.4f)
            openSpeed()
            await("Measuring the time saved… 40%")
        }
    }

    @Test fun speedWouldSave() {
        subscribe()
        shoot("speed-would-save", waitFor = "Subscriptions") {
            measured()
            openSpeed()
            click("Trim silence")
            await("Would save 5 min on this episode")
        }
    }

    @Test fun sleepTimer() {
        subscribe()
        shoot("sleep-timer", waitFor = "Subscriptions") { openPlayer(); press("Sleep timer"); await("End of episode") }
    }

    @Test fun playerControlsInUse() {
        subscribe()
        app.settings.speed.set(1.5f)
        app.settings.skipBackSeconds.set(5)
        app.settings.skipForwardSeconds.set(10)
        app.sleepTimer.startUntilEndOfEpisode()
        shoot("player-in-use", waitFor = "Subscriptions") { openPlayer("Forward 10 seconds") }
    }

    @Test fun playerConnecting() { subscribe(); shoot("player-connecting", waitFor = "Subscriptions") { cast(connected = false); openPlayer() } }

    @Test fun playerCasting() { subscribe(); shoot("player-casting", waitFor = "Subscriptions") { cast(); openPlayer() } }

    @Test fun playerCastingDark() { subscribe(); shoot("player-casting-dark", dark = true, waitFor = "Subscriptions") { cast(); openPlayer() } }

    @Test fun playerCastingFailed() { subscribe(); shoot("player-casting-failed", waitFor = "Subscriptions") { cast(failed = true); openPlayer() } }

    @Test fun playerCastingLargeText() { subscribe(); shoot("player-casting-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { cast(); openPlayer() } }

    @Test fun homeCasting() { subscribe(); shoot("home-casting", waitFor = "Subscriptions") { cast() } }

    @Test fun homeSpeakerLost() {
        subscribe()
        shoot("home-speaker-lost", waitFor = "Subscriptions") {
            app.playback.state.value = PlaybackState(id("The lighthouse"), positionMs = 17 * 60_000 + 42_000, durationMs = 74 * 60_000)
            app.casting.lost.tryEmit(Speaker("Living Room speaker"))
            await("Lost Living Room speaker. Paused on this phone at 17:42.")
        }
    }

    @Test fun speedCasting() { subscribe(); shoot("speed-casting", waitFor = "Subscriptions") { cast(); openSpeed() } }

    private fun cast(connected: Boolean = true, failed: Boolean = false) {
        app.casting.speaker.value = Speaker("Living Room speaker", connected, failed)
        compose.waitForIdle()
    }

    @Test fun homeCompact() { compact(); shoot("home-compact", waitFor = "Subscriptions") { download("Why your bread") } }

    @Test fun homeCompactDark() { compact(); shoot("home-compact-dark", dark = true, waitFor = "Subscriptions") { download("Why your bread") } }

    @Test fun homeCompactLargeText() { compact(); shoot("home-compact-large-text", waitFor = "Subscriptions", fontScale = 1.5f) }

    @Test fun exploreCompact() { compact("tides"); shoot("explore-compact") { openExplore() } }

    @Test fun showPageCompact() {
        compact()
        shoot("show-compact", waitFor = "Subscriptions") { autoDownload("tides"); download("The lighthouse"); openShow() }
    }

    @Test fun showPageCompactLargeText() {
        compact()
        app.settings.autoDownloadAll.set(true)
        shoot("show-compact-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { openShow() }
    }


    @Test fun episodeMenuCompact() {
        compact()
        shoot("episode-menu-compact", waitFor = "Subscriptions") {
            compose.onNode(hasText("Why your bread costs more")).performTouchInput { longClick() }
            await("Mark as played")
        }
    }

    @Test fun layoutChoice() {
        subscribe()
        shoot("layout", waitFor = "Subscriptions") {
            click("Settings")
            compose.onNode(hasText("Layout")).performScrollTo()
            click("Layout")
        }
    }

    @Test fun coversChoice() {
        subscribe()
        shoot("covers", waitFor = "Subscriptions") {
            click("Settings")
            compose.onNode(hasText("Covers in lists")).performScrollTo()
            click("Covers in lists")
        }
    }

    /** Two of the four episodes are played, so Home leaves them out. */
    @Test fun homeCompleted() {
        subscribe()
        markPlayed("Why your bread")
        markPlayed("Who owns")
        shoot("home-completed", waitFor = "Subscriptions") {
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("Who owns", substring = true)).fetchSemanticsNodes().isEmpty() }
        }
    }

    /** Clearing marks nothing as played, and the shows keep their order. */
    @Test fun homeCleared() {
        subscribe()
        shoot("home-cleared", waitFor = "Subscriptions") { press("Clear inbox"); await("Inbox cleared"); await("You’re all caught up") }
    }

    /** The queue is what comes next, if it has anything. */
    @Test fun homeClearedQueued() {
        subscribe()
        shoot("home-cleared-queued", waitFor = "Subscriptions") {
            runBlocking { listOf("Why your bread", "A very long", "Who owns").forEach { app.dao.addToQueue(id(it)) }; app.dao.clearInbox() }
            await("Go to queue")
        }
    }

    @Test fun homeSwipeRight() { subscribe(); shoot("home-swipe-right", waitFor = "Subscriptions") { swipe(200) } }

    @Test fun homeSwipeLeft() { subscribe(); shoot("home-swipe-left", waitFor = "Subscriptions") { swipe(-170) } }

    /** Before letting go counts, with the icons half drawn. */
    @Test fun homeSwipeRightStart() { subscribe(); shoot("home-swipe-right-start", waitFor = "Subscriptions") { swipe(74) } }

    @Test fun homeSwipeLeftStart() { subscribe(); shoot("home-swipe-left-start", waitFor = "Subscriptions") { swipe(-70) } }

    /** Just after letting go began to count. */
    @Test fun homeSwipeSpreading() {
        subscribe()
        shoot("home-swipe-spreading", waitFor = "Subscriptions") {
            compose.mainClock.autoAdvance = false
            swipe(130)
            compose.mainClock.advanceTimeBy(100)
        }
    }

    @Test fun homeSwipeRightDark() { subscribe(); shoot("home-swipe-right-dark", dark = true, waitFor = "Subscriptions") { swipe(200) } }

    @Test fun homeSwipeLeftCompact() { compact(); shoot("home-swipe-left-compact", waitFor = "Subscriptions") { swipe(-170) } }

    @Test fun homeSwipeQueued() {
        subscribe()
        shoot("home-swipe-queued", waitFor = "Subscriptions") {
            // Queueing takes an episode out of the inbox, but some were in both before it did.
            runBlocking { app.dao.addToQueue(id("Why your bread")); app.dao.setInInbox(listOf(id("Why your bread")), true) }
            compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Remove Why your bread", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            swipe(250)
        }
    }

    /** Leaves the finger on a row that has moved [by] this many dp. */
    private fun swipe(by: Int) = compose.onNode(hasText("Why your bread costs more")).performTouchInput {
        down(center)
        // The first bit only tells a swipe from a tap.
        moveBy(Offset(viewConfiguration.touchSlop * if (by > 0) 1 else -1, 0f))
        repeat(10) { moveBy(Offset(by.dp.toPx() / 10, 0f)) }
    }

    /** Before letting go refreshes, with the app's icon half drawn. */
    @Test fun homePull() { subscribe(); shoot("home-pull", waitFor = "Subscriptions") { pull(58) } }

    /** Partway through the animation, with the outer ring opening. */
    @Test fun homeRefreshing() { subscribe(); shoot("home-refreshing", waitFor = "Subscriptions") { refreshing() } }

    @Test fun homeRefreshingDark() { subscribe(); shoot("home-refreshing-dark", dark = true, waitFor = "Subscriptions") { refreshing() } }

    @Test fun homeRefreshed() { subscribe(); shoot("home-refreshed", waitFor = "Subscriptions") { refreshed(Refreshed(failed = 0, new = 3), 1_500) } }

    @Test fun homeRefreshedNothingNewDark() {
        subscribe()
        shoot("home-refreshed-nothing-new-dark", dark = true, waitFor = "Subscriptions") { refreshed(Refreshed(failed = 0, new = 0), 1_500) }
    }

    @Test fun homeRefreshedLargeText() {
        subscribe()
        shoot("home-refreshed-large-text", fontScale = 2f, waitFor = "Subscriptions") { refreshed(Refreshed(failed = 0, new = 12), 1_500) }
    }

    /** The circle alone. The message about it comes from the refresh itself, which this leaves out. */
    @Test fun homeRefreshFailed() { subscribe(); shoot("home-refresh-failed", waitFor = "Subscriptions") { refreshed(Refreshed(failed = 2, new = 1), 900) } }

    @Test fun homeRefreshFailedOne() {
        reachable = setOf("garden", "press")
        subscribe("tides", "garden", "press")
        shoot("home-refresh-failed-one", waitFor = "Subscriptions") { failToRefresh("Couldn’t update Tides") }
    }

    @Test fun homeRefreshFailedTwo() {
        reachable = setOf("garden", "press")
        subscribe("tides", "market", "garden", "press")
        shoot("home-refresh-failed-two", waitFor = "Subscriptions") { failToRefresh("Couldn’t update Market Morning") }
    }

    /** None of the feeds can be reached. */
    @Test fun homeRefreshFailedMany() {
        subscribe()
        addMoreShows()
        shoot("home-refresh-failed-many", waitFor = "Subscriptions") { failToRefresh("Couldn’t update 5 more shows") }
    }

    private fun addMoreShows() = runBlocking {
        listOf("Night Trains", "Slow Cooking", "The Long Way Round: Stories from the Road").forEach {
            app.dao.addShow(Show(feedUrl = "http://localhost:1/$it", title = it, author = "", description = "", imageUrl = "https://example.com/press.png"), emptyList())
        }
    }

    private fun failToRefresh(says: String) {
        model.refresh()
        await(says)
        // Until the circle is gone, and the boxes aren't yet.
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(2_500)
    }

    /** Leaves the finger on the list once the circle has come down [by] this many dp. */
    private fun pull(by: Int) = compose.onNode(hasTestTag("feed")).performTouchInput {
        down(topCenter + Offset(0f, 10f))
        moveBy(Offset(0f, viewConfiguration.touchSlop))
        // The circle moves half as far as the finger.
        repeat(10) { moveBy(Offset(0f, by.dp.toPx() / 5)) }
    }

    private fun refreshing() {
        compose.mainClock.autoAdvance = false
        model.refreshing.value = true
        // Whole at first, and then for most of a round.
        compose.mainClock.advanceTimeBy(1_230)
    }

    private fun refreshed(how: Refreshed, after: Long) {
        refreshing()
        compose.runOnUiThread { model.refreshed.value = how; model.refreshing.value = false }
        compose.mainClock.advanceTimeBy(after)
    }

    @Test fun homeAllCompleted() {
        subscribe()
        markPlayed("")
        shoot("home-all-completed", waitFor = "You’re all caught up")
    }

    /** Of the episodes that the directory finds, one is played and one is started. */
    private fun hear() {
        // It forgets shows without anything you have heard, which these are for a moment.
        // Then it drops old notes, which refreshes the shows and loses episodes that their feeds don't list, as these don't.
        compose.waitUntil(10_000) {
            // It runs on the main thread, which only gets on with things here when it is told to.
            shadowOf(Looper.getMainLooper()).idle()
            app.tidying.isCompleted && app.droppingOldNotes.isCompleted
        }
        runBlocking { storeHeard() }
    }

    private suspend fun storeHeard() {
        suspend fun store(name: String, feedUrl: String): Long {
            val audio = "https://example.com/$name.mp3"
            val show = Show(feedUrl = feedUrl, title = name, author = "", description = "", imageUrl = null, subscribed = false)
            return app.dao.episodesOf(app.dao.addShow(show, listOf(Episode(0, 0, audio, name, "", "", audio, 1, 2_940_000))).id).single().id
        }
        app.dao.setPlayedStates(
            listOf(
                PlayedState(store("garden", server.url("/garden.xml").toString()), 0, played = true, playedAt = 1),
                PlayedState(store("press", "http://localhost:1/press"), 1_200_000, played = false, playedAt = null),
            ),
        )
    }

    private fun markPlayed(title: String) = runBlocking {
        val ids = app.dao.unplayed().map { it.episode }.filter { it.title.startsWith(title) }.map { it.id }
        app.dao.setPlayedStates(ids.map { PlayedState(it, 0, played = true, playedAt = 1) })
    }

    private fun awaitDone() =
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Done, mark", substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun episodeCovers() {
        subscribe()
        app.settings.covers.set(Covers.EPISODE)
    }

    private fun compact(vararg only: String) {
        subscribe(*only)
        app.settings.layout.set(Layout.COMPACT)
    }

    private fun download(title: String) {
        runBlocking { app.dao.saveDownloads(listOf(Download(id(title), DownloadState.DONE, addedAt = 1))) }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Downloaded")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Three episodes that are here, one of them still being measured. */
    private fun measured() = runBlocking {
        app.dao.saveDownloads(
            listOf(
                Download(id("The lighthouse"), DownloadState.DONE, addedAt = 3, trimmedMs = 7 * 60_000 + 20_000),
                Download(id("A very long"), DownloadState.DONE, addedAt = 2),
                Download(id("Why your bread"), DownloadState.DONE, addedAt = 1, trimmedMs = 41_000),
            ),
        )
    }

    /** The lighthouse episode is on its way to the phone. */
    private fun downloading() {
        val id = id("The lighthouse")
        runBlocking { app.dao.saveDownloads(listOf(Download(id, addedAt = 1))) }
        app.downloads.progress.value = mapOf(id to 0.6f)
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            model.nowPlaying.value?.onPhone == 0.6f
        }
    }

    private fun openSpeed() {
        app.settings.speed.set(1.5f)
        app.settings.trimSilence.set(true)
        openPlayer()
        press("Playback speed, 1.5x")
        await("Trim silence")
    }

    private fun openSpeedSetting() {
        app.settings.speed.set(1.5f)
        app.settings.trimSilence.set(true)
        click("Settings")
        await("0 episodes · 41 GB free on this phone")
        click("Playback speed")
        await("Close")
    }

    private fun openEpisodeMenu() {
        press("Options for The lighthouse keeper’s last winter")
        await("Mark as played")
    }

    private fun openHistory() {
        runBlocking {
            val day = 24 * 3_600_000L
            val now = System.currentTimeMillis()
            app.dao.saveProgress(id("Why your bread"), 9 * 60_000, now - day)
            // A date that doesn't move, so the picture stays the same.
            app.dao.finishEpisode(id("Who owns"), Instant.parse("2025-01-09T12:00:00Z").toEpochMilli())
        }
        click("Queue")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Yesterday", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun id(title: String) = runBlocking { app.dao.unplayed().first { it.episode.title.startsWith(title) }.episode.id }

    private fun autoDownload(vararg names: String) = runBlocking {
        app.dao.allShows().filter { show -> names.any { titles[it] == show.title } }.forEach { app.dao.setAutoDownload(it.id, true) }
    }

    private fun openQueue() {
        runBlocking {
            listOf("The lighthouse", "Why your bread", "A very long").forEach { app.dao.addToQueue(id(it)) }
            app.dao.saveDownloads(listOf(Download(id("Why your bread"), DownloadState.DONE, addedAt = 1)))
        }
        click("Queue")
        await("Why your bread costs more")
    }

    private fun play() {
        app.playback.state.value = PlaybackState(id("The lighthouse"), playing = true, positionMs = 17 * 60_000, durationMs = 74 * 60_000)
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("winter, Playing", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    /** One of each kind: loading, held back, failed, here, and played. */
    private fun openDownloads() {
        val loading = id("The lighthouse")
        runBlocking {
            val played = app.dao.shows().first().flatMap { app.dao.episodesOf(it.id) }.first { it.title == "Forty words for fog" }.id
            audio(id("Why your bread"), megabytes = 23)
            audio(played, megabytes = 41)
            app.dao.saveDownloads(
                listOf(
                    Download(loading, addedAt = 4), Download(id("A very long"), wifiOnly = true, addedAt = 3),
                    Download(id("Who owns"), DownloadState.FAILED, addedAt = 2), Download(id("Why your bread"), DownloadState.DONE, addedAt = 1),
                    Download(played, DownloadState.DONE, addedAt = 0),
                ),
            )
            app.dao.addToQueue(id("Why your bread"))
        }
        app.downloads.progress.value = mapOf(loading to 0.45f)
        click("Settings")
        click("Downloaded episodes")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Couldn’t download", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("64 MB")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun nearlyFull() { app.phoneStorage = app.phoneStorage.copy(free = 1_800_000_000) }

    /** An empty file of that size where the app keeps an episode's audio. */
    private fun audio(id: Long, megabytes: Long) {
        val folder = File(app.noBackupFilesDir, "episodes").apply { mkdirs() }
        RandomAccessFile(File(folder, "$id"), "rw").use { it.setLength(megabytes * 1_000_000) }
    }

    /** The parts of a screen load by themselves, in any order. Waits until all of them show what the database has. */
    private fun awaitDatabase() = compose.waitUntil(10_000) {
        // Lets the main thread run, which is how the database's answers arrive.
        compose.waitForIdle()
        runBlocking {
            model.home.value != null && model.queue.value == app.dao.queue().first() && model.downloaded.value == app.dao.downloads().first() &&
                model.heard.value == app.dao.heard().first() && model.subscribed.value == app.repository.subscribed.first() &&
                (model.nowPlaying.value != null || app.dao.lastPlayed().first() == null)
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shoot(
        name: String, dark: Boolean = false, waitFor: String = "Home", fontScale: Float = 1f,
        prepare: () -> Unit = {},
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        show(dark)
        await(waitFor)
        awaitDatabase()
        prepare()
        awaitDatabase()
        captureScreenRoboImage("src/test/screenshots/$name.png")
    }

    private fun show(dark: Boolean = false) {
        model = PodcastsViewModel(app.dao, app.repository, app.playback, app.downloads, app.settings, app.progress, app.sleepTimer, app.watch.hasWatch, app.casting)
        explore = ExploreViewModel(app.directory, app.recentSearches)
        compose.setContent { PodcastsTheme(dark = dark, fromWallpaper = false) { PodcastsRoot(model, explore) } }
    }

    /** Leaves the finger on the screen, partway through going back. */
    private fun swipeBack(edge: Int = BackEventCompat.EDGE_RIGHT) {
        val x = if (edge == BackEventCompat.EDGE_RIGHT) 1f else 0f
        compose.runOnUiThread {
            val back = compose.activity.onBackPressedDispatcher
            back.dispatchOnBackStarted(BackEventCompat(x, 900f, 0f, edge))
            back.dispatchOnBackProgressed(BackEventCompat(x, 900f, 0.4f, edge))
        }
        compose.waitForIdle()
    }

    private fun click(text: String) {
        compose.onNode(hasText(text)).performClick()
        compose.waitForIdle()
    }

    private fun clickFirst(text: String) {
        await(text)
        compose.onAllNodes(hasText(text))[0].performClick()
        compose.waitForIdle()
    }

    private fun press(label: String) {
        compose.onNode(hasContentDescription(label)).performClick()
        compose.waitForIdle()
    }

    private fun await(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun openExplore() {
        click("Explore")
        await("Popular & trending")
    }

    private fun search(text: String) {
        openExplore()
        click("Search podcasts")
        compose.onNode(hasSetTextAction()).performTextReplacement(text)
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("Show results") or hasText("No shows found")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openShow() {
        press("Tides, new episodes")
        await("Harbour Institute")
    }

    private fun openEpisode() {
        clickFirst("The lighthouse keeper’s last winter")
        await("Harbour Institute")
    }

    /** Answers for the podcast directory, and the feed of the show that is opened from it. */
    private fun answer(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        fun link(name: String) = if (name == "garden") server.url("/garden.xml").toString() else "http://localhost:1/$name"
        fun json(vararg fields: Pair<String, Any>) = JSONObject(mapOf(*fields))
        val shows = authors.keys.mapIndexed { i, name ->
            json(
                "kind" to "podcast", "collectionId" to i + 1, "collectionName" to titles.getValue(name),
                "artistName" to authors.getValue(name), "feedUrl" to link(name), "artworkUrl600" to "https://example.com/$name.png",
            )
        }
        val date = Instant.ofEpochMilli(System.currentTimeMillis() - 9 * 3_600_000L - 60_000).toString()
        val episodes = listOf(
            Triple("press", "The night the presses stopped", "One extra edition, forty thousand readers and a machine nobody had serviced since 1989."),
            Triple("garden", "What the soil remembers", "A gardener digs up three centuries of other people’s mistakes."),
        ).map { (name, title, notes) ->
            json(
                "kind" to "podcast-episode", "collectionId" to authors.keys.indexOf(name) + 1, "collectionName" to titles.getValue(name),
                "trackName" to title, "description" to notes, "episodeUrl" to "https://example.com/$name.mp3",
                "releaseDate" to date, "trackTimeMillis" to 2_940_000, "feedUrl" to link(name),
                "artworkUrl600" to "https://example.com/${if (name == "press") "presses" else name}.png",
            )
        }
        fun results(items: List<JSONObject>) = MockResponse(body = json("results" to JSONArray(items)).toString())
        return when {
            path == "/releases" -> MockResponse(body = releases(newest))
            path == "/garden.xml" -> {
                gardenFeedRequests++
                if (gardenFeedWaits) gardenFeedGate.await(20, TimeUnit.SECONDS)
                if (gardenFeedFails) MockResponse(code = 503) else MockResponse(body = gardenFeed)
            }
            path.startsWith("/feed/") -> path.removePrefix("/feed/").let { name ->
                MockResponse(
                    body = """<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
                    <title>${titles[name]}</title><itunes:image href="https://example.com/$name.png"/></channel></rss>""",
                )
            }
            "toppodcasts" in path -> MockResponse(
                body = """{"feed":{"entry":[${(0 until if (longChart) 45 else authors.size).joinToString { """{"id":{"attributes":{"im:id":"${it + 1}"}}}""" }}]}}""",
            )
            path == "/lookup" && longChart -> results(
                request.url.queryParameter("id")!!.split(",").map { id ->
                    // The same few shows again and again, at other addresses.
                    val show = shows[(id.toInt() - 1) % shows.size]
                    JSONObject(show.toString()).put("collectionId", id.toInt()).put("feedUrl", "${show["feedUrl"]}?$id")
                },
            )
            path == "/lookup" -> results(shows + episodes)
            request.url.queryParameter("term") == "zebra" -> results(emptyList())
            request.url.queryParameter("entity") == "podcast" -> results(shows.drop(3) + shows.take(1))
            path == "/search" -> results(episodes)
            else -> MockResponse(code = 404)
        }
    }

    private var gardenNotes = "A gardener digs up three centuries of other people’s mistakes."
    private val gardenFeed
        get() = """<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
            <title>The Patient Garden</title><itunes:author>Garden Press</itunes:author>
            <itunes:image href="https://example.com/garden.png"/>
            <description>Growing things slowly, and fixing what went wrong. Each week a gardener walks us through one bed, one season and one stubborn problem, with advice for plots of any size and for people who have none at all.</description>
            ${gardenEpisode("What the soil remembers", 9, 49, gardenNotes, audio = "garden")}
            ${gardenEpisode("In praise of moss", 57, 33, "It needs no mowing, no feeding and no help from you.")}
            ${gardenEpisode("The hedge that ate the path", 122, 41, "Most repairs start by making the problem worse. This one started with a saw.")}
            </channel></rss>"""

    private fun gardenEpisode(title: String, hoursAgo: Long, minutes: Long, notes: String, audio: String = "$minutes"): String {
        val date = Instant.ofEpochMilli(System.currentTimeMillis() - hoursAgo * 3_600_000 - 60_000)
            .atOffset(ZoneOffset.UTC).format(DateTimeFormatter.RFC_1123_DATE_TIME)
        return "<item><title>$title</title><description>$notes</description><pubDate>$date</pubDate>" +
            "<itunes:duration>${minutes * 60}</itunes:duration><enclosure url=\"https://example.com/$audio.mp3\" type=\"audio/mpeg\"/></item>"
    }

    private fun openPlayer(shows: String = "Forward 30 seconds") {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("mini-player")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText("The lighthouse keeper’s last winter"))[1].performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription(shows)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun subscribe(vararg only: String) = runBlocking {
        val hour = 3_600_000L
        val now = System.currentTimeMillis() - 60_000
        fun episode(title: String, hoursAgo: Long, minutes: Long, notes: String, at: Long = 0) = Episode(
            showId = 0, guid = title, title = title, notes = notes, summary = notes, audioUrl = "", publishedAt = now - hoursAgo * hour,
            durationMs = minutes * 60_000, positionMs = at * 60_000, lastPlayedAt = if (at > 0) now else null,
        )
        val episodes = mapOf(
            "tides" to listOf(
                episode("The lighthouse keeper’s last winter", 3, 74, "In 1911 one keeper stayed behind on the rock after the boat stopped coming. We read the logbook that explains why.", at = 17)
                    .copy(notes = notes ?: keeperNotes, imageUrl = "https://example.com/lighthouse.png"),
                episode("Who owns the beach?", 24 * 4, 52, "A fence went up overnight. By morning there was a queue to climb it.")
                    .copy(imageUrl = "https://example.com/beach.png"),
                episode("Forty words for fog", 24 * 6, 38, "A harbour pilot teaches us to see with our ears.").copy(played = true),
            ),
            "market" to listOf(episode("Why your bread costs more", 5, 24, "Flour is cheap again, so what are you paying for? A baker opens the books.")),
            "orbit" to listOf(episode("A very long title about the small moons of Saturn and the people who spend decades looking for them", 26, 57, "Two astronomers compare notes.").copy(imageUrl = "https://example.com/moons.png")),
        )
        covers.keys.filter { only.isEmpty() || it in only }.forEach { name ->
            val title = titles.getValue(name)
            val stored = app.dao.addShow(Show(feedUrl = if (name in reachable) server.url("/feed/$name").toString() else "http://localhost:1/$name", title = title, author = authors.getValue(name), description = "Life along the coast, from harbour pilots to seaweed farmers.", imageUrl = "https://example.com/$name.png"), episodes[name].orEmpty())
            // Storing an episode leaves out what you did with it, which comes after.
            val ids = app.dao.episodesOf(stored.id).associate { it.guid to it.id }
            for (episode in episodes[name].orEmpty()) {
                val id = ids.getValue(episode.guid)
                episode.lastPlayedAt?.let { app.dao.saveProgress(id, episode.positionMs, it) }
                if (episode.played) {
                    app.dao.setPlayedStates(listOf(PlayedState(id, 0, played = true, playedAt = 1)))
                    // As the next refresh would, because Home doesn't list it.
                    app.dao.setNotes(id, "")
                }
            }
        }
    }

    private companion object {
        const val AUTO_SIZE = "6.2 MB of 25 MB · Auto, every episode kept"
        const val LIMITED_SIZE = "23 MB of 25 MB · Auto, up to 600 episodes per podcast"
    }

    private val covers = linkedMapOf(
        "tides" to Color(0xFF2B5C7A), "market" to Color(0xFFD9822B), "orbit" to Color(0xFF3D2F6B),
        "garden" to Color(0xFF4E7F45), "press" to Color(0xFFB23A48),
    )
    private val episodeCovers = mapOf(
        "lighthouse" to Color(0xFFE3B23C), "beach" to Color(0xFF7FB7BE), "moons" to Color(0xFF9A8FBF), "presses" to Color(0xFF2E2E2E),
    )
    private val keeperNotes = """<p>In 1911 one keeper stayed behind on the rock after the boat stopped coming. We read the logbook that explains why.</p>
        <p>Historian Lena Voss joins us at the harbour. Her book is <a href="https://example.com/book">The Lamp Room</a>.</p>
        <ul><li>00:00 The last boat</li><li>12:40 What a keeper ate</li><li>27:15 The storm</li></ul>
        <p>Produced by Tom Arrey.</p>"""
    private val formattedNotes = """<p>In 1911 <i>one keeper</i> stayed behind on the rock after the boat stopped coming.</p>
        <p><img src="https://example.com/rock.jpg"></p>
        <h2>Guests</h2><p><b>Lena Voss</b> spent nine years on the logbook.</p>
        <ul><li>Her book is <a href="https://example.com/book">The Lamp Room</a></li><li>She talks about it at the harbour, every second Sunday of the month</li></ul>
        <h3>Ten things in the lamp room</h3><ol><li>A lamp</li><li>Oil for one winter, and a letter that promises more of it</li><li>Rope</li><li>A clock</li>
        <li>Salt</li><li>Two chairs</li><li>A flag</li><li>Maps</li><li>Soap</li><li>The logbook, which was found under the stairs</li></ol>"""
    private val timestampNotes = """<p>In 1911 one keeper stayed behind on the rock after the boat stopped coming. Then, a historian tells us what the logbook leaves out.</p>
        <p><br></p><p>(0:00) Intro</p><p>(2:33) The last boat</p><p>(32:55) What a keeper ate through a winter with no deliveries</p><p>(01:06:22) The storm</p>
        <p><br></p><p>Host: Tom Arrey</p><p>Guest: Lena Voss</p><p>Producers: Ada Finch and Joan Hale</p>"""
    private val authors = linkedMapOf(
        "tides" to "Harbour Institute", "press" to "Civic Desk", "market" to "Penny Lane Audio", "garden" to "Garden Press", "orbit" to "Halden Audio",
    )
    private val titles = mapOf(
        "tides" to "Tides", "market" to "Market Morning", "orbit" to "Low Orbit", "garden" to "The Patient Garden", "press" to "Stop Press",
    )
}

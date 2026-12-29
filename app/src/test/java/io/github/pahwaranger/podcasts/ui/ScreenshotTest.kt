package io.github.pahwaranger.podcasts.ui

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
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
import io.github.pahwaranger.podcasts.Layout
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.PlayedState
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.feed.ListedShow
import io.github.pahwaranger.podcasts.watch.Peer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

/** Compares the real screens with the saved pictures in src/test/screenshots. */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    private val server = MockWebServer()
    private lateinit var model: PodcastsViewModel

    @Before fun startDirectory() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request)
        }
        server.start()
        app.directoryUrl = server.url("/").toString()
    }

    @After fun stopDirectory() = server.close()

    @OptIn(DelicateCoilApi::class)
    @Before fun paintArtwork() {
        val engine = FakeImageLoaderEngine.Builder().apply {
            covers.forEach { (name, color) -> intercept("https://example.com/$name.png", ColorImage(color.toArgb())) }
        }.build()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).components { add(engine) }.build())
    }

    @Test fun emptyHome() = shoot("home-empty", waitFor = "Find shows")

    @Test fun homeLight() { subscribe(); shoot("home-light", waitFor = "Subscriptions") }

    @Test fun homeDark() { subscribe(); shoot("home-dark", dark = true, waitFor = "Subscriptions") }

    @Test fun homeLargeText() { subscribe(); shoot("home-large-text", waitFor = "Subscriptions", fontScale = 1.5f) }

    @Test fun subscriptions() { subscribe(); shoot("subscriptions", waitFor = "Subscriptions") { click("See all") } }

    @Test fun addByRss() { subscribe(); shoot("add-by-rss", waitFor = "Subscriptions") { click("See all"); press("Add by RSS link") } }

    @Test fun explore() { subscribe("tides"); shoot("explore") { openExplore() } }

    @Test fun exploreDark() { subscribe("tides"); shoot("explore-dark", dark = true) { openExplore() } }

    @Test fun search() = shoot("search") { search("the") }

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

    @Test fun playerAdsMarked() { subscribe(); shoot("player-ads-marked", waitFor = "Subscriptions") { ads(29 * 60_000L to 31 * 60_000L); openPlayer() } }

    @Test fun playerAds() { subscribe(); shoot("player-ads", waitFor = "Subscriptions") { inAds(); openPlayer() } }

    @Test fun playerAdsDark() { subscribe(); shoot("player-ads-dark", dark = true, waitFor = "Subscriptions") { inAds(); openPlayer() } }

    @Test fun playerAdsLargeText() { subscribe(); shoot("player-ads-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { inAds(); openPlayer() } }

    @Test fun playerAdsSkipped() { subscribe(); shoot("player-ads-skipped", waitFor = "Subscriptions") { inAds(); openPlayer(); skipped() } }

    @Test fun miniPlayerAds() { subscribe(); shoot("mini-player-ads", waitFor = "Subscriptions") { inAds() } }

    @Test fun miniPlayerAdsSkipped() { subscribe(); shoot("mini-player-ads-skipped", waitFor = "Subscriptions") { inAds(); skipped() } }

    @Test fun homeAds() { compact(); shoot("home-ads", waitFor = "Subscriptions") { adsHere() } }

    @Test fun homeAdsDark() { compact(); shoot("home-ads-dark", dark = true, waitFor = "Subscriptions") { adsHere() } }

    @Test fun homeAdsComfortable() { subscribe(); shoot("home-ads-comfortable", waitFor = "Subscriptions") { adsHere() } }

    @Test fun episodeAds() { subscribe(); shoot("episode-ads", waitFor = "Subscriptions") { adsHere(); openEpisode(); await("3 ad breaks, 4 min in all. You can skip them.") } }

    @Test fun episodeNoAds() {
        compact()
        shoot("episode-no-ads", waitFor = "Subscriptions") {
            adsHere()
            clickFirst("Who owns the beach?")
            await("No skippable ads found in this download.")
        }
    }

    @Test fun adChoice() {
        subscribe()
        shoot("ad-choice", waitFor = "Subscriptions") {
            click("Settings")
            click("Ads in downloaded episodes")
        }
    }

    @Test fun queue() { subscribe(); shoot("queue", waitFor = "Subscriptions") { openQueue() } }

    @Test fun queueDark() { subscribe(); shoot("queue-dark", dark = true, waitFor = "Subscriptions") { openQueue() } }

    @Test fun queueLargeText() { subscribe(); shoot("queue-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { openQueue() } }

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

    @Test fun downloadsMenu() { subscribe(); shoot("downloads-menu", waitFor = "Subscriptions") { openDownloads(); press("More options") } }

    @Test fun settings() { subscribe(); shoot("settings", waitFor = "Subscriptions") { autoDownload("tides", "orbit"); click("Settings") } }

    @Test fun settingsWatch() {
        subscribe()
        app.wire.peer.value = Peer.NEAR
        shoot("settings-watch", waitFor = "Subscriptions") { click("Settings"); compose.onNode(hasText("Next 5")).performScrollTo() }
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
            autoDownload("tides", "orbit"); click("Settings"); click("Auto Downloading"); swipeBack()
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

    @Test fun historyCompact() { compact(); shoot("history-compact", waitFor = "Subscriptions") { openHistory() } }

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

    @Test fun queueCompact() { compact(); shoot("queue-compact", waitFor = "Subscriptions") { openQueue() } }

    @Test fun downloadsCompact() { compact(); shoot("downloads-compact", waitFor = "Subscriptions") { openDownloads() } }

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

    @Test fun homeCompleted() { subscribe(); complete(); shoot("home-completed", waitFor = "Subscriptions") { awaitDone() } }

    @Test fun homeCompletedDark() { subscribe(); complete(); shoot("home-completed-dark", dark = true, waitFor = "Subscriptions") { awaitDone() } }

    @Test fun homeCompletedLargeText() { subscribe(); complete(); shoot("home-completed-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { awaitDone() } }

    @Test fun homeCompletedCompact() {
        compact()
        complete()
        shoot("home-completed-compact", waitFor = "Subscriptions") { awaitDone() }
    }

    @Test fun homeCompletedCompactLargeText() {
        compact()
        complete()
        shoot("home-completed-compact-large-text", waitFor = "Subscriptions", fontScale = 1.5f) { awaitDone() }
    }

    @Test fun homeAllCompleted() {
        subscribe()
        markPlayed("")
        shoot("home-all-completed", waitFor = "Show completed episodes")
    }

    @Test fun showCompletedChoice() {
        subscribe()
        app.settings.showCompleted.set(true)
        shoot("show-completed", waitFor = "Subscriptions") {
            click("Settings")
            compose.onNode(hasText("Show completed episodes")).performScrollTo()
        }
    }

    /** Two of the four episodes are completed, and Home shows them. */
    private fun complete() {
        app.settings.showCompleted.set(true)
        markPlayed("Why your bread")
        markPlayed("Who owns")
    }

    private fun markPlayed(title: String) = runBlocking {
        val ids = app.dao.newEpisodes().first().map { it.episode }.filter { it.title.startsWith(title) }.map { it.id }
        app.dao.setPlayedStates(ids.map { PlayedState(it, 0, played = true, playedAt = 1) })
    }

    private fun awaitDone() =
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Done, mark", substring = true)).fetchSemanticsNodes().isNotEmpty() }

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

    /** The lighthouse episode, which stopped at 17:00 of 74:00, is on the phone with ads at both ends and one more run of them. */
    private fun ads(more: Pair<Long, Long>) {
        val ads = listOf(AdBreak(0, 60_000), AdBreak(more.first, more.second), AdBreak(73 * 60_000, 74 * 60_000))
        runBlocking { app.dao.saveDownloads(listOf(Download(id("The lighthouse"), DownloadState.DONE, addedAt = 1, trimmedMs = 0, ads = ads))) }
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

    /** Ads in one that was started and in one that wasn't, and none in a third. */
    private fun adsHere() {
        fun here(title: String, vararg ads: AdBreak) = Download(id(title), DownloadState.DONE, addedAt = 1, trimmedMs = 0, ads = ads.toList())
        val minute = 60_000L
        runBlocking {
            app.dao.saveDownloads(
                listOf(
                    here("The lighthouse", AdBreak(0, minute), AdBreak(29 * minute, 31 * minute), AdBreak(73 * minute, 74 * minute)),
                    here("Why your bread", AdBreak(0, 15_000), AdBreak(12 * minute, 13 * minute)),
                    here("Who owns"),
                ),
            )
        }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("has ads", substring = true)).fetchSemanticsNodes().size >= 2 }
    }

    private fun inAds() {
        ads(16 * 60_000 + 38_000L to 18 * 60_000 + 13_000L)
        await("Ads · 1:13 left")
    }

    /** With the player open, its button comes after the small player's. */
    private fun skipped() {
        compose.onAllNodes(hasText("Skip ads")).onLast().performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Undo", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Ads ·", substring = true)).fetchSemanticsNodes().isEmpty() }
    }

    private fun openSpeed() {
        app.settings.speed.set(1.5f)
        app.settings.trimSilence.set(true)
        openPlayer()
        press("Playback speed, 1.5x")
        await("Trim silence")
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

    private fun id(title: String) = runBlocking { app.dao.newEpisodes().first().first { it.episode.title.startsWith(title) }.episode.id }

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

    /** One of each kind: loading, held back, failed, here, and played. */
    private fun openDownloads() {
        val loading = id("The lighthouse")
        runBlocking {
            val played = app.dao.latestEpisodes().first().first { it.episode.title == "Forty words for fog" }.episode.id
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
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shoot(
        name: String, dark: Boolean = false, waitFor: String = "Home", fontScale: Float = 1f,
        prepare: () -> Unit = {},
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        model = PodcastsViewModel(app.dao, app.repository, app.playback, app.downloads, app.settings, app.progress, app.sleepTimer, app.adSkipper, app.watch.hasWatch)
        val explore = ExploreViewModel(app.directory, app.recentSearches)
        compose.setContent { PodcastsTheme(dark = dark, fromWallpaper = false) { PodcastsRoot(model, explore) } }
        await(waitFor)
        // The mini player loads by itself, and can come after the rest.
        if (runBlocking { app.dao.lastPlayed().first() } != null) {
            compose.waitUntil(10_000) {
                // Lets the main thread run, which is how the database's answer arrives.
                compose.waitForIdle()
                model.nowPlaying.value != null
            }
        }
        prepare()
        compose.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/$name.png")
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
                "artworkUrl600" to "https://example.com/$name.png",
            )
        }
        fun results(items: List<JSONObject>) = MockResponse(body = json("results" to JSONArray(items)).toString())
        return when {
            path == "/garden.xml" -> MockResponse(body = gardenFeed)
            "toppodcasts" in path -> MockResponse(
                body = """{"feed":{"entry":[${authors.keys.indices.joinToString { """{"id":{"attributes":{"im:id":"${it + 1}"}}}""" }}]}}""",
            )
            path == "/lookup" -> results(shows + episodes)
            request.url.queryParameter("term") == "zebra" -> results(emptyList())
            request.url.queryParameter("entity") == "podcast" -> results(shows.drop(3) + shows.take(1))
            path == "/search" -> results(episodes)
            else -> MockResponse(code = 404)
        }
    }

    private val gardenFeed
        get() = """<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
            <title>The Patient Garden</title><itunes:author>Garden Press</itunes:author>
            <itunes:image href="https://example.com/garden.png"/>
            <description>Growing things slowly, and fixing what went wrong. Each week a gardener walks us through one bed, one season and one stubborn problem, with advice for plots of any size and for people who have none at all.</description>
            ${gardenEpisode("What the soil remembers", 9, 49, "A gardener digs up three centuries of other people’s mistakes.")}
            ${gardenEpisode("In praise of moss", 57, 33, "It needs no mowing, no feeding and no help from you.")}
            ${gardenEpisode("The hedge that ate the path", 122, 41, "Most repairs start by making the problem worse. This one started with a saw.")}
            </channel></rss>"""

    private fun gardenEpisode(title: String, hoursAgo: Long, minutes: Long, notes: String): String {
        val date = Instant.ofEpochMilli(System.currentTimeMillis() - hoursAgo * 3_600_000 - 60_000)
            .atOffset(ZoneOffset.UTC).format(DateTimeFormatter.RFC_1123_DATE_TIME)
        return "<item><title>$title</title><description>$notes</description><pubDate>$date</pubDate>" +
            "<itunes:duration>${minutes * 60}</itunes:duration><enclosure url=\"https://example.com/$minutes.mp3\" type=\"audio/mpeg\"/></item>"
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
                    .copy(notes = keeperNotes),
                episode("Who owns the beach?", 24 * 4, 52, "A fence went up overnight. By morning there was a queue to climb it."),
                episode("Forty words for fog", 24 * 6, 38, "A harbour pilot teaches us to see with our ears.").copy(played = true),
            ),
            "market" to listOf(episode("Why your bread costs more", 5, 24, "Flour is cheap again, so what are you paying for? A baker opens the books.")),
            "orbit" to listOf(episode("A very long title about the small moons of Saturn and the people who spend decades looking for them", 26, 57, "Two astronomers compare notes.")),
        )
        covers.keys.filter { only.isEmpty() || it in only }.forEach { name ->
            val title = titles.getValue(name)
            app.dao.addShow(Show(feedUrl = "http://localhost:1/$name", title = title, author = authors.getValue(name), description = "Life along the coast, from harbour pilots to seaweed farmers.", imageUrl = "https://example.com/$name.png"), episodes[name].orEmpty())
        }
    }

    private val covers = linkedMapOf(
        "tides" to Color(0xFF2B5C7A), "market" to Color(0xFFD9822B), "orbit" to Color(0xFF3D2F6B),
        "garden" to Color(0xFF4E7F45), "press" to Color(0xFFB23A48),
    )
    private val keeperNotes = """<p>In 1911 one keeper stayed behind on the rock after the boat stopped coming. We read the logbook that explains why.</p>
        <p>Historian Lena Voss joins us at the harbour. Her book is <a href="https://example.com/book">The Lamp Room</a>.</p>
        <ul><li>00:00 The last boat</li><li>12:40 What a keeper ate</li><li>27:15 The storm</li></ul>
        <p>Produced by Tom Arrey.</p>"""
    private val authors = linkedMapOf(
        "tides" to "Harbour Institute", "press" to "Civic Desk", "market" to "Penny Lane Audio", "garden" to "Garden Press", "orbit" to "Halden Audio",
    )
    private val titles = mapOf(
        "tides" to "Tides", "market" to "Market Morning", "orbit" to "Low Orbit", "garden" to "The Patient Garden", "press" to "Stop Press",
    )
}

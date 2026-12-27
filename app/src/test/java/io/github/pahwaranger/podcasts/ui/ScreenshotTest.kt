package io.github.pahwaranger.podcasts.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.test.FakeImageLoaderEngine
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.Show
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

/** Compares the real screens with the saved pictures in src/test/screenshots. */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    @OptIn(DelicateCoilApi::class)
    @Before fun paintArtwork() {
        val engine = FakeImageLoaderEngine.Builder().apply {
            covers.forEach { (name, color) -> intercept("https://example.com/$name.png", ColorImage(color.toArgb())) }
        }.build()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).components { add(engine) }.build())
    }

    @Test fun emptyHome() = shoot("home-empty")

    @Test fun homeLight() { subscribe(); shoot("home-light", waitFor = "Subscriptions") }

    @Test fun homeDark() { subscribe(); shoot("home-dark", dark = true, waitFor = "Subscriptions") }

    @Test fun homeLargeText() { subscribe(); shoot("home-large-text", waitFor = "Subscriptions", fontScale = 1.5f) }

    @Test fun subscriptions() { subscribe(); shoot("subscriptions", waitFor = "Subscriptions") { click("More") } }

    @Test fun addByRss() = shoot("add-by-rss") { click("Add by RSS link") }

    @Test fun playerLight() { subscribe(); shoot("player-light", waitFor = "Subscriptions") { openPlayer() } }

    @Test fun playerDark() { subscribe(); shoot("player-dark", dark = true, waitFor = "Subscriptions") { openPlayer() } }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shoot(
        name: String, dark: Boolean = false, waitFor: String = "Your new episodes go here", fontScale: Float = 1f,
        prepare: () -> Unit = {},
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        val model = PodcastsViewModel(app.dao, app.repository, app.playback)
        compose.setContent { PodcastsTheme(dark = dark, fromWallpaper = false) { PodcastsRoot(model) } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(waitFor)).fetchSemanticsNodes().isNotEmpty() }
        prepare()
        compose.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/$name.png")
    }

    private fun click(text: String) {
        compose.onNode(hasText(text)).performClick()
        compose.waitForIdle()
    }

    private fun openPlayer() {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("mini-player")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText("The lighthouse keeper’s last winter"))[1].performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Forward 30 seconds")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun subscribe() = runBlocking {
        val hour = 3_600_000L
        val now = System.currentTimeMillis() - 60_000
        fun episode(title: String, hoursAgo: Long, minutes: Long, notes: String, at: Long = 0) = Episode(
            showId = 0, guid = title, title = title, notes = notes, summary = notes, audioUrl = "", publishedAt = now - hoursAgo * hour,
            durationMs = minutes * 60_000, positionMs = at * 60_000, lastPlayedAt = if (at > 0) now else null,
        )
        val episodes = mapOf(
            "tides" to listOf(
                episode("The lighthouse keeper’s last winter", 3, 74, "In 1911 one keeper stayed behind on the rock after the boat stopped coming. We read the logbook that explains why.", at = 17),
            ),
            "market" to listOf(episode("Why your bread costs more", 5, 24, "Flour is cheap again, so what are you paying for? A baker opens the books.")),
            "orbit" to listOf(episode("A very long title about the small moons of Saturn and the people who spend decades looking for them", 26, 57, "Two astronomers compare notes.")),
        )
        covers.keys.forEach { name ->
            val title = titles.getValue(name)
            app.dao.addShow(Show(feedUrl = "http://localhost:1/$name", title = title, author = "", description = "", imageUrl = "https://example.com/$name.png"), episodes[name].orEmpty())
        }
    }

    private val covers = linkedMapOf(
        "tides" to Color(0xFF2B5C7A), "market" to Color(0xFFD9822B), "orbit" to Color(0xFF3D2F6B),
        "garden" to Color(0xFF4E7F45), "press" to Color(0xFFB23A48),
    )
    private val titles = mapOf(
        "tides" to "Tides", "market" to "Market Morning", "orbit" to "Low Orbit", "garden" to "The Patient Garden", "press" to "Stop Press",
    )
}

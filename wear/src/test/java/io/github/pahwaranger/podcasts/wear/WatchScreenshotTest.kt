package io.github.pahwaranger.podcasts.wear

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performRotaryScrollInput
import androidx.compose.ui.test.performScrollToNode
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material3.TimeSource
import androidx.wear.compose.material3.TimeText
import androidx.wear.protolayout.DeviceParametersBuilders.DEVICE_PLATFORM_WEAR_OS
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.DeviceParametersBuilders.SCREEN_SHAPE_ROUND
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ProtoLayoutScope
import androidx.wear.protolayout.expression.VersionBuilders
import androidx.wear.protolayout.material3.materialScopeWithResources
import androidx.wear.tiles.renderer.TileRenderer
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.rendering.ComplicationDrawable
import androidx.wear.watchface.complications.rendering.ComplicationStyle
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.pahwaranger.podcasts.watch.Peer
import io.github.pahwaranger.podcasts.watch.WatchEpisode
import io.github.pahwaranger.podcasts.wear.ui.WatchRoot
import io.github.pahwaranger.podcasts.wear.ui.WatchTheme
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Compares the real screens with the saved pictures in src/test/screenshots. */
@OptIn(ExperimentalRoborazziApi::class, ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class WatchScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<TestWatchApp>()
    private val saving = MutableStateFlow<Saving?>(null)

    @Before fun paint() {
        listOf(0xFF2B5D7A, 0xFFD9822B, 0xFF5A48A0, 0xFFB03A48, 0xFF4F8244).forEachIndexed { i, color ->
            val picture = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(color.toInt()) }
            app.wire.picture(i + 1L, ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
        }
        // What plays is in the middle of the queue.
        app.wire.tell(sampleLibrary.copy(queue = listOf(bread, keeper, moons)))
        app.wire.tell(sampleNow)
    }

    @Test fun home() = shoot("home")

    @Test fun homeUpdate() = shootUpdate("home-update")

    @Test fun homeUpdateAllow() {
        app.installer.allowed = false
        shootUpdate("home-update-allow")
        compose.onNodeWithText("First allow updates").performClick()
        compose.waitForIdle()
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(compose.activity).nextStartedActivity.action)
    }

    private fun shootUpdate(name: String) {
        // As the last look for new versions left it.
        app.getSharedPreferences("updates", Context.MODE_PRIVATE).edit(commit = true) { putString("update_available", "99.0") }
        shoot(name) {
            compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Update to 99.0"))
        }
    }

    @Test fun player() = shoot("player") { openPlayer() }

    @Test fun volume() {
        // Paused, because turning the crown sets its place going again.
        app.wire.tell(sampleNow.copy(playing = false))
        shoot("volume") {
            openPlayer()
            compose.mainClock.autoAdvance = false
            compose.onAllNodes(isRoot()).onFirst().performRotaryScrollInput { rotateToScrollVertically(50f) }
            compose.mainClock.advanceTimeBy(1_200)
        }
    }

    @Test fun more() = shoot("more") { openPlayer(); press("More") }

    @Test fun speed() = shoot("speed") { openPlayer(); click("1.0x") }

    @Test fun sleep() = shoot("sleep") { openPlayer(); press("More"); click("Sleep timer") }

    @Test fun sleepOn() {
        app.wire.tell(sampleNow.copy(sleepAtEnd = true))
        shoot("sleep-on") { openPlayer(); press("More"); click("Sleep timer") }
    }

    @Test fun queue() = shoot("queue") { click("Queue") }

    @Test fun newEpisodes() = shoot("new-episodes") { click("New episodes") }

    @Test fun shows() = shoot("shows") { click("Shows") }

    @Test fun episode() = shoot("episode") { click("Queue"); click(bread.title) }

    @Test fun playOn() = shoot("play-on") { openPlayer(); press("More"); click("Playing on") }

    @Test fun savingQueue() {
        saving.value = Saving(2, 5)
        shoot("saving") { click("Saving your queue") }
    }

    @Test fun queueAway() { leave(keeper, bread, moons, frost); shoot("queue-away") { click("Queue") } }

    @Test fun headphones() {
        app.headphones.value = false
        leave(keeper, bread)
        shoot("headphones") { click("Queue"); click(bread.title) }
    }

    @Test fun playerHere() {
        leave(keeper)
        shoot("player-here") { openPlayer(); press("Play") }
    }

    @Test fun nothingSaved() { leave(); shoot("nothing-saved") }

    @Test fun tile() = tile("tile", small = false)

    @Test fun tileSmall() = tile("tile-small", small = true)

    /** As Android's own drawing of complications has it. A watch face may draw the same differently, in its own colours. */
    @Test fun complication() {
        val quiet = sampleLibrary.copy(latest = emptyList())
        val paused = sampleNow.copy(playing = false)
        val round = listOf(
            complicationOf(sampleNow, quiet, false, 0), complicationOf(paused, quiet, false, 0),
            complicationOf(sampleNow, sampleLibrary, false, 0), complicationOf(null, quiet.copy(queue = emptyList()), false, 0),
        ).mapIndexed { i, content -> Triple(ComplicationType.RANGED_VALUE, content, Rect(118 + i % 2 * 120, 78 + i / 2 * 116, 218 + i % 2 * 120, 178 + i / 2 * 116)) }
        val wide = Triple(ComplicationType.LONG_TEXT, complicationOf(sampleNow, sampleLibrary, false, 0), Rect(108, 314, 348, 384))
        val view = object : View(compose.activity) {
            override fun onDraw(canvas: Canvas) {
                canvas.drawColor(Color.BLACK)
                (round + wide).forEach { (type, content, place) ->
                    ComplicationDrawable(app).apply {
                        setComplicationData(dataOf(app, type, content, moving = false)!!, false)
                        activeStyle.iconColor = 0xFF88CFFC.toInt()
                        activeStyle.rangedValuePrimaryColor = 0xFF88CFFC.toInt()
                        activeStyle.rangedValueSecondaryColor = 0xFF364954.toInt()
                        activeStyle.rangedValueRingWidth = 6
                        activeStyle.borderStyle = ComplicationStyle.BORDER_STYLE_NONE
                        bounds = place
                        draw(canvas)
                    }
                }
            }
        }
        compose.activity.runOnUiThread { compose.activity.setContentView(view) }
        shadowOf(Looper.getMainLooper()).idle()
        save("complication")
    }

    private fun tile(name: String, small: Boolean) {
        val size = if (small) 192 else 228
        if (small) RuntimeEnvironment.setQualifiers("+w192dp-h192dp")
        val device = DeviceParameters.Builder().setScreenWidthDp(size).setScreenHeightDp(size).setScreenDensity(2f).setFontScale(1f)
            .setScreenShape(SCREEN_SHAPE_ROUND).setDevicePlatform(DEVICE_PLATFORM_WEAR_OS)
            .setRendererSchemaVersion(VersionBuilders.VersionInfo.Builder().setMajor(1).setMinor(600).build()).build()
        val scope = ProtoLayoutScope()
        val layout = materialScopeWithResources(app, scope, device, allowDynamicTheme = false, defaultColorScheme = TileColors) {
            layoutOf(tileOf(sampleNow.copy(playing = false), sampleLibrary, 0))
        }
        val frame = FrameLayout(compose.activity).apply { setBackgroundColor(Color.BLACK) }
        compose.activity.runOnUiThread { compose.activity.setContentView(frame) }
        val drawn = TileRenderer(app, { it.run() }) { }.inflateAsync(LayoutElementBuilders.Layout.fromLayoutElement(layout), scope.collectResources(), frame)
        repeat(100) { if (!drawn.isDone) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) } }
        drawn.get()
        save(name)
    }

    @Test fun homeSmall() = shoot("home-small", small = true)

    @Test fun playerSmall() = shoot("player-small", small = true) { openPlayer() }

    @Test fun speedSmall() = shoot("speed-small", small = true) { openPlayer(); press("More"); click("Playback speed") }

    @Test fun sleepSmall() = shoot("sleep-small", small = true) { openPlayer(); press("More"); click("Sleep timer") }

    @Test fun nothingSavedSmall() { leave(); shoot("nothing-saved-small", small = true) }

    @Test fun headphonesSmall() {
        app.headphones.value = false
        leave(keeper, bread)
        shoot("headphones-small", small = true) { click("Queue"); click(bread.title) }
    }

    @Test fun homeLargeText() = shoot("home-large-text", small = true, fontScale = 1.24f)

    @Test fun playerLargeText() = shoot("player-large-text", small = true, fontScale = 1.24f) { openPlayer() }

    /** Without the phone, and with these on the watch. */
    private fun leave(vararg saved: WatchEpisode) {
        val folder = File(app.noBackupFilesDir, "episodes").apply { mkdirs() }
        app.wire.tell(sampleLibrary.copy(queue = listOf(bread, moons, frost)))
        app.wire.tell(sampleNow.copy(playing = false))
        shadowOf(Looper.getMainLooper()).idle()
        saved.forEach { File(folder, "${it.id}").writeText("audio") }
        app.store.saved.set(saved.map { Saved(it) })
        app.wire.peer.value = Peer.AWAY
    }

    private fun openPlayer() = click(keeper.title)

    private fun click(text: String) {
        val lists = compose.onAllNodes(hasScrollToNodeAction())
        if (lists.fetchSemanticsNodes().isNotEmpty()) lists.onLast().performScrollToNode(hasText(text, substring = true))
        compose.onAllNodes(hasText(text, substring = true)).onLast().performClick()
        compose.waitForIdle()
    }

    private fun press(label: String) {
        compose.onNode(hasContentDescription(label)).performClick()
        compose.waitForIdle()
    }

    private fun shoot(name: String, small: Boolean = false, fontScale: Float = 1f, prepare: () -> Unit = {}) {
        if (small) RuntimeEnvironment.setQualifiers("+w192dp-h192dp")
        RuntimeEnvironment.setFontScale(fontScale)
        val time = object : TimeSource {
            @Composable override fun currentTime() = "10:10"
        }
        compose.setContent { WatchTheme { WatchRoot(app.model, app.version, saving, app.updater, time = { TimeText(timeSource = time) }) } }
        compose.waitForIdle()
        prepare()
        if (compose.mainClock.autoAdvance) compose.waitForIdle()
        save(name)
    }

    private fun save(name: String) = captureScreenRoboImage(
        "src/test/screenshots/$name.png",
        roborazziOptions = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(applyDeviceCrop = true)),
    )
}

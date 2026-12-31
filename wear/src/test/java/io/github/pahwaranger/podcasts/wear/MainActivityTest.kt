package io.github.pahwaranger.podcasts.wear

import android.content.Intent
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.pahwaranger.podcasts.watch.Ask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<TestWatchApp>()

    /** Found the way Wear OS finds it: by its action, among this app's screens. */
    private val remote = Intent(MainActivity.REMOTE_MEDIA).addCategory(Intent.CATEGORY_DEFAULT).run {
        val found = app.packageManager.queryIntentActivities(setPackage(app.packageName), 0).single().activityInfo
        setClassName(found.packageName, found.name)
    }

    private fun await(label: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `what plays on the phone opens in the player, and can be paused`() {
        app.wire.tell(sampleLibrary)
        app.wire.tell(sampleNow)
        ActivityScenario.launch<MainActivity>(remote).use {
            await("Pause")
            compose.onNode(hasContentDescription("Pause")).performClick()
            compose.waitForIdle()
            assertTrue(Ask.Pause in app.wire.asked)
        }
    }

    @Test fun `it looks for a new version each time it opens`() {
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            assertEquals(1, app.looks)
            screen.moveToState(Lifecycle.State.CREATED)
            screen.moveToState(Lifecycle.State.RESUMED)
            assertEquals(2, app.looks)
        }
    }

    @Test fun `it takes over from an episode that is paused on the watch, also when the app is open`() {
        app.wire.tell(sampleLibrary)
        app.wire.tell(sampleNow)
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            await("Pause")
            compose.runOnIdle {
                app.model.moveTo(watch = true)
                app.model.pause()
            }
            await("Play")
            assertTrue(app.model.here.value)
            screen.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, remote) }
            await("Pause")
            assertFalse(app.model.here.value)
        }
    }
}

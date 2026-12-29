package io.github.pahwaranger.podcasts

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.data.AdChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsTest {
    private val store = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("old", Context.MODE_PRIVATE)

    @Test fun `the layout is kept, and starts out comfortable`() {
        assertEquals(Layout.COMFORTABLE, Settings(store).layout.value)
        Settings(store).layout.set(Layout.COMPACT)
        assertEquals(Layout.COMPACT, Settings(store).layout.value)
    }

    @Test fun `ads get a button until you choose otherwise`() {
        assertEquals(AdChoice.BUTTON, Settings(store).ads.value)
        Settings(store).ads.set(AdChoice.SKIP)
        assertEquals(AdChoice.SKIP, Settings(store).ads.value)
    }

    @Test fun `the old switch for downloads counts once, and never turns on every show`() {
        assertFalse("Never touched", Settings(store).takeOldDownloadsOff())
        store.edit { putBoolean("auto_download", true) }
        assertFalse(Settings(store).autoDownloadAll.value)
        assertFalse(Settings(store).takeOldDownloadsOff())
        store.edit { putBoolean("auto_download", false) }
        assertTrue(Settings(store).takeOldDownloadsOff())
        assertFalse(Settings(store).takeOldDownloadsOff())
    }
}

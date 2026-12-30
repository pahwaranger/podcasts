package io.github.pahwaranger.podcasts

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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

    @Test fun `the choice of covers is kept, and starts out with the show's`() {
        assertEquals(Covers.SHOW, Settings(store).covers.value)
        Settings(store).covers.set(Covers.EPISODE)
        assertEquals(Covers.EPISODE, Settings(store).covers.value)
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

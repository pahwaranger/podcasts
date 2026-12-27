package io.github.pahwaranger.podcasts

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One choice, kept on the phone. */
class Setting<T>(initial: T, private val save: (T) -> Unit) {
    private val state = MutableStateFlow(initial)
    val flow: StateFlow<T> = state
    val value get() = state.value

    fun set(value: T) {
        state.value = value
        save(value)
    }
}

class Settings(private val store: SharedPreferences) {
    /** Nothing downloads by itself until you also pick a show. */
    val autoDownload = flag("auto_download", true)
    val wifiOnly = flag("wifi_only", true)
    val playNext = flag("play_next", true)

    /** Days to keep a download after you finish the episode. */
    val keepCompletedDays = days("keep_completed_days", 1)

    /** Days to keep a download that you haven't finished, counted from when you last played it. */
    val keepUnfinishedDays = days("keep_unfinished_days", 30)

    private fun flag(key: String, default: Boolean) =
        Setting(store.getBoolean(key, default)) { store.edit { putBoolean(key, it) } }

    private fun days(key: String, default: Int) = Setting(store.getInt(key, default)) { store.edit { putInt(key, it) } }

    companion object {
        /** In place of a number of days. */
        const val FOREVER = 0
    }
}

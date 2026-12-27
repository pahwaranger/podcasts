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

enum class Theme { SYSTEM, LIGHT, DARK }

class Settings(private val store: SharedPreferences) {
    /** Nothing downloads by itself until you also pick a show. */
    val autoDownload = flag("auto_download", true)
    val wifiOnly = flag("wifi_only", true)
    val playNext = flag("play_next", true)

    val skipBackSeconds = number("skip_back_seconds", 10)
    val skipForwardSeconds = number("skip_forward_seconds", 30)

    /** How fast every episode plays, where 1 is as recorded. */
    val speed = Setting(store.getFloat("speed", 1f)) { store.edit { putFloat("speed", it) } }
    val trimSilence = flag("trim_silence", false)
    val theme = Setting(Theme.entries.firstOrNull { it.name == store.getString("theme", null) } ?: Theme.SYSTEM) {
        store.edit { putString("theme", it.name) }
    }

    /** History shows only what you listened to after this. The places in those episodes are kept. */
    val historyClearedAt = Setting(store.getLong("history_cleared_at", 0)) { store.edit { putLong("history_cleared_at", it) } }

    /** Days to keep a download after you finish the episode. */
    val keepCompletedDays = number("keep_completed_days", 1)

    /** Days to keep a download that you haven't finished, counted from when you last played it. */
    val keepUnfinishedDays = number("keep_unfinished_days", 30)

    private fun flag(key: String, default: Boolean) =
        Setting(store.getBoolean(key, default)) { store.edit { putBoolean(key, it) } }

    private fun number(key: String, default: Int) = Setting(store.getInt(key, default)) { store.edit { putInt(key, it) } }

    companion object {
        /** In place of a number of days. */
        const val FOREVER = 0
    }
}

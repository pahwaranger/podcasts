package io.github.pahwaranger.podcasts

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.pahwaranger.podcasts.data.ALL_EPISODES
import java.util.UUID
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

enum class Layout { COMFORTABLE, COMPACT }

/** Whose picture stands next to an episode. */
enum class Covers { SHOW, EPISODE }

class Settings(private val store: SharedPreferences) {
    /** Downloads the new episodes of every show, whatever each show is set to. */
    val autoDownloadAll = flag("auto_download_all", false)

    /** Downloads whatever joins the queue. */
    val autoDownloadQueue = flag("auto_download_queue", false)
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
    val layout = Setting(Layout.entries.firstOrNull { it.name == store.getString("layout", null) } ?: Layout.COMFORTABLE) {
        store.edit { putString("layout", it.name) }
    }

    /** What lists that mix shows have next to each episode. A show's own page always has the episode's cover. */
    val covers = Setting(Covers.entries.firstOrNull { it.name == store.getString("covers", null) } ?: Covers.SHOW) {
        store.edit { putString("covers", it.name) }
    }

    /** The Queue tab also lists what you listened to. */
    val showHistory = flag("show_history", true)

    /** History shows only what you listened to after this. The places in those episodes are kept. */
    val historyClearedAt = Setting(store.getLong("history_cleared_at", 0)) { store.edit { putLong("history_cleared_at", it) } }

    /** Days to keep a download after you finish the episode. */
    val keepCompletedDays = number("keep_completed_days", 1)

    /** Days to keep a download that you haven't finished, counted from when you last played it. */
    val keepUnfinishedDays = number("keep_unfinished_days", 30)

    /** Whether the app decides how many episodes of each show to store, so that the database stays small enough for a backup. */
    val autoEpisodeLimit = flag("auto_episode_limit", true)

    /** What it decided on. */
    val foundEpisodeLimit = number("found_episode_limit", ALL_EPISODES)

    /** Your own choice, for when it doesn't decide. */
    val episodeLimit = number("episode_limit", ALL_EPISODES)

    /** Whether the watch saves what plays next, so that you can leave the phone behind. */
    val keepOnWatch = flag("keep_on_watch", true)

    /** How many episodes of the queue the watch saves. */
    val watchEpisodes = number("watch_episodes", 5)

    /** Tells this phone from another one that the watch may have known. */
    val phoneId: String by lazy {
        store.getString("phone_id", null) ?: UUID.randomUUID().toString().also { store.edit { putString("phone_id", it) } }
    }

    /** The last thing you did on the watch that this phone knows of, by the watch's clock. */
    val watchSeen = Setting(store.getLong("watch_seen", 0)) { store.edit { putLong("watch_seen", it) } }

    /**
     * Older versions had one switch that turned off the downloads of every show. Returns true, once, if it was off:
     * the shows chosen back then must not start downloading now that the switch is gone.
     */
    fun takeOldDownloadsOff(): Boolean {
        val off = !store.getBoolean("auto_download", true)
        store.edit { remove("auto_download") }
        return off
    }

    /** Whether the notes that older versions stored for every episode are gone. */
    val oldNotesDropped = flag("old_notes_dropped", false)

    private fun flag(key: String, default: Boolean) =
        Setting(store.getBoolean(key, default)) { store.edit { putBoolean(key, it) } }

    private fun number(key: String, default: Int) = Setting(store.getInt(key, default)) { store.edit { putInt(key, it) } }

    companion object {
        /** In place of a number of days. */
        const val FOREVER = 0
    }
}

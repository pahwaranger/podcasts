package io.github.pahwaranger.podcasts.wear

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.watch.Report
import io.github.pahwaranger.podcasts.watch.WatchEpisode
import io.github.pahwaranger.podcasts.watch.WatchJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** An episode whose audio is on the watch. */
@Serializable
data class Saved(val episode: WatchEpisode, val at: Long, val ads: List<AdBreak> = emptyList())

/** What the watch has to remember by itself. Everything else comes from the phone. */
class WatchStore(private val store: SharedPreferences) {
    /** What you did here and the phone may not know yet. */
    val report = Kept("report", Report.serializer(), Report("", 0))
    val saved = Kept("saved", ListSerializer(Saved.serializer()), emptyList())

    inner class Kept<T>(private val key: String, private val kind: KSerializer<T>, empty: T) {
        private val state = MutableStateFlow(
            try {
                store.getString(key, null)?.let { WatchJson.decodeFromString(kind, it) } ?: empty
            } catch (_: IllegalArgumentException) {
                empty
            },
        )
        val flow: StateFlow<T> = state
        val value get() = state.value

        fun set(value: T) {
            state.value = value
            store.edit { putString(key, WatchJson.encodeToString(kind, value)) }
        }
    }
}

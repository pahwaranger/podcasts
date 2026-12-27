package io.github.pahwaranger.podcasts.directory

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The last few searches that led somewhere, newest first. They stay on this phone. */
class RecentSearches(private val saved: SharedPreferences) {
    private val _all = MutableStateFlow(saved.getString(KEY, null)?.split("\n").orEmpty())
    val all: StateFlow<List<String>> = _all

    fun add(search: String) {
        val text = search.trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) return
        _all.value = (listOf(text) + _all.value.filter { !it.equals(text, ignoreCase = true) }).take(8)
        saved.edit { putString(KEY, _all.value.joinToString("\n")) }
    }

    private companion object {
        const val KEY = "recent"
    }
}

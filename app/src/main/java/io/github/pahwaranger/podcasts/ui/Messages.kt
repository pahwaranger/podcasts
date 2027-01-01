package io.github.pahwaranger.podcasts.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R

/** Messages that come and go together, each in a box of its own. */
class Boxes(val texts: List<String>) : SnackbarVisuals {
    override val message = texts.joinToString("\n")
    override val actionLabel: String? = null
    override val withDismissAction = false
    // Several take longer to read.
    override val duration = if (texts.size > 1) SnackbarDuration.Long else SnackbarDuration.Short
}

/** A box for each show. Past [most] boxes, the last one counts the rest, so that they don't cover the screen. */
fun refreshFailures(shows: List<String>, resources: Resources, most: Int = 4): List<String> {
    val named = if (shows.size > most) shows.take(most - 1) else shows
    val rest = shows.size - named.size
    return named.map { resources.getString(R.string.refresh_failed, it) } +
        if (rest > 0) listOf(resources.getQuantityString(R.plurals.refresh_failed_more, rest, rest)) else emptyList()
}

@Composable
fun MessageHost(state: SnackbarHostState) = SnackbarHost(state) { data ->
    val boxes = data.visuals as? Boxes
    if (boxes == null) Snackbar(data)
    else Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        boxes.texts.forEach { Snackbar { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
    }
}

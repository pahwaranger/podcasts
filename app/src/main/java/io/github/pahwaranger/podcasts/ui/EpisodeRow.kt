package io.github.pahwaranger.podcasts.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.EpisodeWithShow

/**
 * One episode in the compact layout. Pressing and holding it opens the menu, which has the buttons that don't fit.
 * [show] is null on the show's own page. The queue has a [handle] in place of its button. A completed episode on Home
 * has [onUnplayed] in place of both buttons. One in History keeps them, and only looks [done].
 */
@Composable
fun EpisodeRow(
    episode: Episode, status: EpisodeStatus, label: String?, onOpen: () -> Unit, show: EpisodeWithShow? = null,
    handle: (@Composable () -> Unit)? = null, onUnplayed: (() -> Unit)? = null, done: Boolean = onUnplayed != null,
) {
    Row(Modifier.fillMaxWidth().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        handle?.invoke()
        Row(
            Modifier.weight(1f)
                .combinedClickable(
                    onLongClickLabel = stringResource(R.string.options_for, episode.title), onLongClick = status.onMenu, onClick = onOpen,
                )
                .heightIn(min = if (show == null) 60.dp else 64.dp)
                .padding(start = if (handle == null) 16.dp else 0.dp, top = 6.dp, bottom = 6.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            if (show != null) Artwork(show.showImageUrl, 40.dp, Modifier.completedFade(done), corner = 4.dp)
            Column {
                Text(
                    episode.title, color = episodeInk(done), style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                val state = if (onUnplayed == null) stateLabel(episode, status.playing) else episode.durationMs?.let { lengthLabel(it) }
                Details(show?.showTitle, listOfNotNull(label, state).joinToString(DOT), status.download, status.progress)
            }
        }
        if (onUnplayed != null) {
            DoneButton(episode, onUnplayed)
            return@Row
        }
        if (handle == null) QueueButton(episode, status, Modifier.width(42.dp))
        val play = playAction(episode, status.playing)
        IconButton(status.onToggle, Modifier.width(46.dp).semantics { contentDescription = play }) {
            PlayIcon(episode, status.playing, 30.dp)
        }
    }
}

/** Marks a completed episode as unplayed. */
@Composable
private fun DoneButton(episode: Episode, onClick: () -> Unit) {
    val action = stringResource(R.string.done_action, episode.title)
    Row(
        Modifier.height(48.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = action }.padding(start = 12.dp, end = 10.dp).clearAndSetSemantics {},
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        val blue = MaterialTheme.colorScheme.primary
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), blue)
        Text(stringResource(R.string.done), color = blue, style = MaterialTheme.typography.labelMedium)
    }
}

const val DOT = " · "

/** One line. When it is too long, the name of the show gives way. */
@Composable
private fun Details(show: String?, rest: String, download: Download?, progress: Float?) {
    val style = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.padding(top = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        if (download != null) DownloadMark(download, progress)
        if (show != null) Text(show, Modifier.weight(1f, fill = false), muted, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (rest.isNotEmpty()) {
            Text(if (show == null) rest else DOT + rest, color = muted, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DownloadMark(download: Download, progress: Float?) {
    val modifier = Modifier.padding(end = 4.dp).size(14.dp)
    when (download.state) {
        DownloadState.DONE -> Icon(painterResource(R.drawable.ic_arrow_circle_down_filled), stringResource(R.string.downloaded), modifier, doneColor)
        DownloadState.FAILED, DownloadState.NO_SPACE ->
            Icon(painterResource(R.drawable.ic_error), stringResource(R.string.download_failed), modifier, MaterialTheme.colorScheme.error)
        DownloadState.WAITING -> {
            val label = stringResource(if (progress == null) R.string.download_waiting else R.string.downloading)
            CircularProgressIndicator(
                progress = { progress ?: 0f }, modifier = modifier.semantics { contentDescription = label }, strokeWidth = 2.dp, gapSize = 0.dp,
            )
        }
    }
}

package io.github.pahwaranger.podcasts.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.AdChoice
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode

/** What the buttons under any episode show and do, wherever it is listed. */
class EpisodeActions(
    val playingId: Long?,
    val queued: Set<Long>,
    val downloads: Map<Long, Download>,
    val progress: Map<Long, Float>,
    val onToggle: (Long) -> Unit,
    val onQueue: (Long) -> Unit,
    val onDownload: (Long) -> Unit,
    val onMenu: (Long) -> Unit,
    /** Lists show one short row for each episode. */
    val compact: Boolean = false,
    val adChoice: AdChoice = AdChoice.BUTTON,
) {
    fun status(id: Long): EpisodeStatus = status(id) { action -> action(id) }

    /** For an episode that may not be stored yet. [withId] finds its id once a button is pressed. */
    fun status(id: Long?, withId: ((Long) -> Unit) -> Unit) = EpisodeStatus(
        playing = id != null && id == playingId,
        queued = id in queued,
        download = downloads[id],
        progress = progress[id],
        onToggle = { withId(onToggle) },
        onQueue = { withId(onQueue) },
        onDownload = { withId(onDownload) },
        onMenu = { withId(onMenu) },
        compact = compact,
        ads = downloads[id]?.takeIf { it.state == DownloadState.DONE && adChoice != AdChoice.PLAY }?.ads,
    )
}

class EpisodeStatus(
    val playing: Boolean,
    val queued: Boolean,
    val download: Download?,
    val progress: Float?,
    val onToggle: () -> Unit,
    val onQueue: () -> Unit,
    val onDownload: () -> Unit,
    val onMenu: () -> Unit,
    val compact: Boolean,
    /** Null when the episode hasn't been searched for ads, or they shouldn't be marked. */
    val ads: List<AdBreak>?,
)

/** Narrower than a usual button, so that the gap between the icons is the same as the one before the first. */
private val CLOSE = 39.dp

/** Play, queue and download, or only [unplay] if that is given, then a menu at the far end. [onDownloads] is as in [DownloadButton]. */
@Composable
fun EpisodeButtons(
    episode: Episode, status: EpisodeStatus, modifier: Modifier = Modifier, unplay: (() -> Unit)? = null, onDownloads: Boolean = false,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (unplay != null) {
            DonePill(episode, unplay)
        } else {
            PlayPill(episode, status, Modifier.padding(end = 8.5.dp))
            QueueButton(episode, status, Modifier.width(CLOSE))
            DownloadButton(episode, status, Modifier.width(CLOSE), onDownloads)
        }
        Spacer(Modifier.weight(1f))
        SmallButton(
            R.drawable.ic_more_vert, stringResource(R.string.options_for, episode.title), MaterialTheme.colorScheme.primary, status.onMenu,
        )
    }
}

@Composable
fun QueueButton(episode: Episode, status: EpisodeStatus, modifier: Modifier = Modifier) = SmallButton(
    if (status.queued) R.drawable.ic_check_circle_filled else R.drawable.ic_playlist_add,
    stringResource(if (status.queued) R.string.remove_from_queue else R.string.add_to_queue, episode.title),
    if (status.queued) doneColor else MaterialTheme.colorScheme.primary,
    status.onQueue,
    modifier,
)

/** Everything on the Downloads page is downloaded, so there ([onDownloads]) it shows a bin instead of a green mark. */
@Composable
fun DownloadButton(episode: Episode, status: EpisodeStatus, modifier: Modifier, onDownloads: Boolean = false) {
    val title = episode.title
    val blue = MaterialTheme.colorScheme.primary
    when (status.download?.state) {
        null -> SmallButton(R.drawable.ic_arrow_circle_down, stringResource(R.string.download_episode, title), blue, status.onDownload, modifier)
        DownloadState.DONE -> SmallButton(
            if (onDownloads) R.drawable.ic_delete else R.drawable.ic_arrow_circle_down_filled, stringResource(R.string.remove_download, title),
            if (onDownloads) blue else doneColor, status.onDownload, modifier,
        )
        DownloadState.FAILED, DownloadState.NO_SPACE ->
            SmallButton(R.drawable.ic_error, stringResource(R.string.retry_download, title), MaterialTheme.colorScheme.error, status.onDownload, modifier)
        DownloadState.WAITING -> {
            val label = stringResource(R.string.cancel_download, title)
            IconButton(status.onDownload, modifier.semantics { contentDescription = label }) {
                CircularProgressIndicator(
                    progress = { status.progress ?: 0f }, modifier = Modifier.size(20.dp), strokeWidth = 2.dp, gapSize = 0.dp,
                )
                Box(Modifier.size(6.dp).background(blue))
            }
        }
    }
}

@Composable
private fun SmallButton(@DrawableRes icon: Int, label: String, tint: Color, onClick: () -> Unit, modifier: Modifier = Modifier) =
    IconButton(onClick, modifier) { Icon(painterResource(icon), label, tint = tint) }

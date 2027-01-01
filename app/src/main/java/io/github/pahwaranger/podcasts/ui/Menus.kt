package io.github.pahwaranger.podcasts.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.Show

/**
 * The menu of one episode. [onNotes] or [onShow] is null on the page that it would open.
 * With [allButtons] it also has those that the compact layout, the Queue tab and the Downloads page have no room for.
 */
@Composable
fun EpisodeMenu(
    row: EpisodeWithShow, status: EpisodeStatus, allButtons: Boolean, onDismiss: () -> Unit, onPlayed: (Boolean) -> Unit, onNotes: (() -> Unit)?, onShow: (() -> Unit)?,
) {
    MenuSheet(row.showImageUrl, row.episode.title, row.showTitle, onDismiss) {
        if (allButtons) {
            if (status.queued) SheetItem(R.drawable.ic_playlist_remove, stringResource(R.string.menu_unqueue)) { onDismiss(); status.onQueue() }
            else SheetItem(R.drawable.ic_playlist_add, stringResource(R.string.menu_queue)) { onDismiss(); status.onQueue() }
            val (icon, label) = when (status.download?.state) {
                null -> R.drawable.ic_arrow_circle_down to R.string.menu_download
                DownloadState.DONE -> R.drawable.ic_delete to R.string.menu_remove_download
                DownloadState.FAILED, DownloadState.NO_SPACE -> R.drawable.ic_replay to R.string.menu_retry_download
                DownloadState.WAITING -> R.drawable.ic_close to R.string.menu_cancel_download
            }
            SheetItem(icon, stringResource(label)) { onDismiss(); status.onDownload() }
        }
        if (row.episode.played) SheetItem(R.drawable.ic_unpublished, stringResource(R.string.mark_unplayed)) { onPlayed(false) }
        else SheetItem(R.drawable.ic_check_circle, stringResource(R.string.mark_played)) { onPlayed(true) }
        onNotes?.let { SheetItem(R.drawable.ic_notes, stringResource(R.string.episode_notes), it) }
        onShow?.let { SheetItem(R.drawable.ic_podcasts, stringResource(R.string.go_to_show), it) }
    }
}

@Composable
fun ShowMenu(show: Show, onDismiss: () -> Unit, onSubscribe: () -> Unit, onAllPlayed: () -> Unit) {
    MenuSheet(show.imageUrl, show.title, show.author, onDismiss) {
        if (show.subscribed) SheetItem(R.drawable.ic_remove_circle, stringResource(R.string.unsubscribe), onSubscribe)
        else SheetItem(R.drawable.ic_add_circle, stringResource(R.string.subscribe), onSubscribe)
        SheetItem(R.drawable.ic_done_all, stringResource(R.string.mark_all_played), onAllPlayed)
    }
}

/** Slides up from the bottom, and says at the top what it is about. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MenuSheet(imageUrl: String?, title: String, detail: String, onDismiss: () -> Unit, items: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 14.dp, bottom = 10.dp).testTag("menu")) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Artwork(imageUrl, 40.dp, corner = 4.dp)
                Column {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider(Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            items()
        }
    }
}

@Composable
private fun SheetItem(@DrawableRes icon: Int, label: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(label, style = MaterialTheme.typography.bodyMedium)
}

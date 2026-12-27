package io.github.pahwaranger.podcasts.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadRow
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import kotlinx.coroutines.flow.collectLatest

@Composable
fun QueueScreen(
    queue: List<EpisodeWithShow>?,
    actions: EpisodeActions,
    now: Long,
    onBack: () -> Unit,
    onReorder: (List<Long>) -> Unit,
    onClear: () -> Unit,
    onSettings: () -> Unit,
    onEpisode: (Long) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.queue), onBack) {
            MoreMenu { close ->
                MenuItem(R.drawable.ic_playlist_remove, stringResource(R.string.clear_queue)) { close(); onClear() }
                MenuItem(R.drawable.ic_settings, stringResource(R.string.settings)) { close(); onSettings() }
            }
        }
        if (queue == null) return@Column
        if (queue.isEmpty()) {
            Empty(stringResource(R.string.queue_empty_title), stringResource(R.string.queue_empty_body))
            return@Column
        }
        val list = rememberLazyListState()
        val commit by rememberUpdatedState(onReorder)
        val order = remember(list) { DragOrder(list) { commit(it) } }
        LaunchedEffect(queue) { order.follow(queue.map { it.episode.id }) }
        LaunchedEffect(order) { snapshotFlow { list.layoutInfo to order.offset }.collect { order.swap() } }
        LaunchedEffect(order) {
            snapshotFlow { order.pastEdge() != 0f }.collectLatest { past ->
                while (past && order.scrollAtEdge()) withFrameNanos { }
            }
        }
        val rows = order.arrange(queue) { it.episode.id }
        LazyColumn(Modifier.fillMaxSize().testTag("queue"), list) {
            items(rows, key = { it.episode.id }) { row ->
                val id = row.episode.id
                val held = order.dragged == id
                val modifier = if (held) {
                    Modifier.zIndex(1f).graphicsLayer { translationY = order.offset }.shadow(6.dp)
                } else {
                    Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                }
                ListedCard(
                    row, ageLabel(row.episode.publishedAt, now, actions.compact).orEmpty(), actions.status(id), { onEpisode(id) },
                    modifier.background(MaterialTheme.colorScheme.surface),
                ) {
                    Handle(row.episode.title, id, order, rows.map { it.episode.id }, onReorder)
                }
            }
        }
    }
}

/** Drags the row. Screen readers get "Move up" and "Move down" instead. */
@Composable
private fun Handle(title: String, id: Long, order: DragOrder, ids: List<Long>, onReorder: (List<Long>) -> Unit) {
    val label = stringResource(R.string.reorder, title)
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    val at = ids.indexOf(id)
    fun move(name: String, to: Int) = CustomAccessibilityAction(name) { onReorder(ids.moved(at, to)); true }
    Box(
        Modifier.padding(start = 4.dp).size(48.dp)
            .pointerInput(id) {
                detectDragGestures(
                    onDragStart = { order.start(id) },
                    onDragEnd = order::end,
                    onDragCancel = order::end,
                ) { change, by ->
                    change.consume()
                    order.drag(by.y)
                }
            }
            .semantics {
                contentDescription = label
                customActions = listOfNotNull(
                    if (at > 0) move(up, at - 1) else null,
                    if (at < ids.lastIndex) move(down, at + 1) else null,
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_drag_handle), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Follows the finger as it drags a row, and reports the new order once it lets go. */
private class DragOrder(private val list: LazyListState, private val onDone: (List<Long>) -> Unit) {
    var dragged by mutableStateOf<Long?>(null)
        private set

    /** How far the row is drawn from its place in the list. */
    var offset by mutableFloatStateOf(0f)
        private set

    /** The order on screen, from the start of a drag until the stored order has caught up. */
    private var order by mutableStateOf<List<Long>?>(null)
    private var stored: List<Long> = emptyList()

    fun <T> arrange(rows: List<T>, id: (T) -> Long): List<T> {
        val places = order?.withIndex()?.associate { (i, id) -> id to i } ?: return rows
        return rows.sortedBy { places[id(it)] ?: Int.MAX_VALUE }
    }

    /** The stored queue changed. */
    fun follow(ids: List<Long>) {
        stored = ids
        if (dragged == null) order = null
    }

    fun start(id: Long) {
        order = stored
        offset = 0f
        dragged = id
    }

    fun drag(by: Float) {
        offset += by
    }

    fun end() {
        swap()
        dragged = null
        offset = 0f
        // Keeps showing the new order while it is being stored.
        order?.let { if (it == stored) order = null else onDone(it) }
    }

    /** Moves the held row to where its middle is now. */
    fun swap() {
        val id = dragged ?: return
        val ids = order ?: return
        val visible = list.layoutInfo.visibleItemsInfo
        val row = visible.firstOrNull { it.key == id } ?: return
        // The finger can move several times before the list shows the last swap. Until then its places are out of date.
        if (row.index != ids.indexOf(id)) return
        val middle = (row.offset + offset + row.size / 2f).coerceIn(visible.first().offset + 1f, visible.last().run { offset + size - 1f })
        val over = visible.firstOrNull { middle > it.offset && middle < it.offset + it.size }
        if (over == null || over === row) return
        val lands = if (over.index > row.index) over.offset + over.size - row.size else over.offset
        val from = ids.indexOf(id)
        val to = ids.indexOf(over.key)
        if (from < 0 || to < 0) return
        // Otherwise the list would scroll to follow its first row.
        if (row.index == list.firstVisibleItemIndex || over.index == list.firstVisibleItemIndex) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        order = ids.moved(from, to)
        offset += row.offset - lands
    }

    /** How far the held row sticks out at the top (negative) or bottom of the list. */
    fun pastEdge(): Float {
        val layout = list.layoutInfo
        val row = layout.visibleItemsInfo.firstOrNull { it.key == dragged } ?: return 0f
        val top = row.offset + offset
        return when {
            top < layout.viewportStartOffset -> top - layout.viewportStartOffset
            top + row.size > layout.viewportEndOffset -> top + row.size - layout.viewportEndOffset
            else -> 0f
        }
    }

    /** Scrolls a little towards the edge that the row is held against. Returns false when there is no more to see. */
    suspend fun scrollAtEdge(): Boolean {
        val scrolled = list.scrollBy(pastEdge().coerceIn(-MOST_PER_FRAME, MOST_PER_FRAME))
        offset += scrolled
        return scrolled != 0f
    }

    private companion object {
        const val MOST_PER_FRAME = 24f
    }
}

private fun List<Long>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

@Composable
fun DownloadsScreen(
    downloads: List<DownloadRow>?,
    actions: EpisodeActions,
    now: Long,
    onBack: () -> Unit,
    onRemove: (RemoveDownloads) -> Unit,
    onSettings: () -> Unit,
    onEpisode: (Long) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.downloads), onBack) {
            MoreMenu { close ->
                MenuItem(R.drawable.ic_delete, stringResource(R.string.remove_all)) { close(); onRemove(RemoveDownloads.ALL) }
                MenuItem(R.drawable.ic_delete, stringResource(R.string.remove_old)) { close(); onRemove(RemoveDownloads.OLD) }
                MenuItem(R.drawable.ic_delete, stringResource(R.string.remove_played)) { close(); onRemove(RemoveDownloads.PLAYED) }
                MenuItem(R.drawable.ic_settings, stringResource(R.string.settings)) { close(); onSettings() }
            }
        }
        if (downloads == null) return@Column
        if (downloads.isEmpty()) {
            Empty(stringResource(R.string.downloads_empty_title), stringResource(R.string.downloads_empty_body))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize().testTag("downloads")) {
            items(downloads, key = { it.download.episodeId }) { (row, download) ->
                val status = actions.status(row.episode.id)
                val label = downloadLabel(download, loading = status.progress != null) ?: ageLabel(row.episode.publishedAt, now, actions.compact)
                ListedCard(row, label.orEmpty(), status, { onEpisode(row.episode.id) }, Modifier.animateItem())
            }
        }
    }
}

/** What you listened to, under the day you last did. */
@Composable
fun HistoryScreen(
    history: List<EpisodeWithShow>?,
    actions: EpisodeActions,
    now: Long,
    onBack: () -> Unit,
    onClear: () -> Unit,
    onSettings: () -> Unit,
    onEpisode: (Long) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.history), onBack) {
            MoreMenu { close ->
                if (!history.isNullOrEmpty()) MenuItem(R.drawable.ic_delete, stringResource(R.string.clear_history)) { close(); onClear() }
                MenuItem(R.drawable.ic_settings, stringResource(R.string.settings)) { close(); onSettings() }
            }
        }
        if (history == null) return@Column
        if (history.isEmpty()) {
            Empty(stringResource(R.string.history_empty_title), stringResource(R.string.history_empty_body))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize().testTag("history")) {
            items(history, key = { it.episode.id }) { row ->
                val id = row.episode.id
                ListedCard(row, dayLabel(row.episode.lastPlayedAt ?: 0, now), actions.status(id), { onEpisode(id) }, Modifier.animateItem())
            }
        }
    }
}

/** Says why an episode isn't here yet, or null when there is nothing to explain. */
@Composable
private fun downloadLabel(download: Download, loading: Boolean): String? = when (download.state) {
    DownloadState.DONE -> null
    DownloadState.FAILED -> stringResource(R.string.download_failed)
    DownloadState.NO_SPACE -> stringResource(R.string.download_no_space)
    DownloadState.WAITING -> when {
        loading -> null
        download.wifiOnly -> stringResource(R.string.download_waiting_wifi)
        else -> stringResource(R.string.download_waiting)
    }
}

/** One episode in a list you made yourself: a line about it, its title, and the buttons. */
@Composable
private fun ListedCard(
    row: EpisodeWithShow, label: String, status: EpisodeStatus, onOpen: () -> Unit, modifier: Modifier = Modifier,
    handle: (@Composable () -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        if (status.compact) EpisodeRow(row.episode, status, label.ifEmpty { null }, onOpen, row, handle)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            handle?.invoke()
            val start = if (handle == null) 16.dp else 0.dp
            Column(Modifier.weight(1f).padding(bottom = 10.dp)) {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = start, end = 16.dp, top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Artwork(row.showImageUrl, 36.dp, corner = 4.dp)
                    Column {
                        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(row.episode.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                EpisodeButtons(row.episode, status, Modifier.padding(start = start, end = 8.dp, top = 8.dp))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
fun MoreMenu(items: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(R.drawable.ic_more_vert, stringResource(R.string.more_options)) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }) { items { open = false } }
    }
}

@Composable
fun MenuItem(@DrawableRes icon: Int, label: String, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
    onClick = onClick,
    leadingIcon = { Icon(painterResource(icon), null) },
)

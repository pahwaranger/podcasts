package io.github.pahwaranger.podcasts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Show

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    version: String,
    home: HomeState?,
    /** How many episodes the queue has, or null until that is known. */
    queued: Int?,
    actions: EpisodeActions,
    refreshing: Boolean,
    now: Long,
    onRefresh: () -> Unit,
    onClear: () -> Unit,
    onRemove: (Long) -> Unit,
    onMore: () -> Unit,
    onQueue: () -> Unit,
    onFind: () -> Unit,
    onImport: () -> Unit,
    onAdd: () -> Unit,
    onShow: (feedUrl: String) -> Unit,
    onEpisode: (Long) -> Unit,
    castButton: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        MainBar(version = version, actions = castButton)
        if (home == null) return@Column
        if (home.shows.isEmpty()) {
            NoSubscriptions(onFind, onImport, onAdd)
            return@Column
        }
        PullToRefreshBox(refreshing, onRefresh, Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().testTag("feed")) {
                item(key = "shows") { Carousel(home.shows, actions.compact, onMore, onShow) }
                if (home.episodes.isNotEmpty()) item(key = "inbox") { InboxHeading(actions.compact, onClear) }
                items(home.episodes, key = { it.episode.id }) { row ->
                    val status = actions.status(row.episode.id)
                    val remove = { onRemove(row.episode.id) }
                    val removeLabel = stringResource(R.string.remove_from_inbox)
                    // The rows below move up when one goes.
                    SwipeRow(status.queued, status.onQueue, remove, Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) {
                        EpisodeCard(
                            row, status, now,
                            onShow = { onShow(row.showFeedUrl) },
                            onOpen = { onEpisode(row.episode.id) },
                            // Screen readers can't swipe a row, and adding to the queue has a button.
                            opener = Modifier.semantics { customActions = listOf(CustomAccessibilityAction(removeLabel) { remove(); true }) },
                        )
                    }
                }
                if (home.episodes.isEmpty() && !refreshing && queued != null) {
                    item(key = "caught-up") {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        CaughtUp(queued, onQueue, onFind)
                    }
                }
            }
        }
    }
}

/** Leads on to the queue, or to Explore if that is empty too. */
@Composable
private fun CaughtUp(queued: Int, onQueue: () -> Unit, onFind: () -> Unit) = Empty(
    stringResource(R.string.caught_up_title),
    if (queued > 0) pluralStringResource(R.plurals.caught_up_queued, queued, queued) else stringResource(R.string.caught_up_nothing_queued),
) {
    if (queued > 0) EmptyAction(R.drawable.ic_playlist_play, stringResource(R.string.go_to_queue), onClick = onQueue)
    else EmptyAction(R.drawable.ic_search, stringResource(R.string.explore_podcasts), onClick = onFind)
}

@Composable
private fun InboxHeading(compact: Boolean, onClear: () -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    HomeHeading(stringResource(R.string.inbox), compact) {
        IconButton(onClear) {
            Icon(painterResource(R.drawable.ic_clear_all), stringResource(R.string.clear_inbox), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** The title above a part of Home, with its [action] at the end. */
@Composable
private fun HomeHeading(title: String, compact: Boolean, action: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().height(if (compact) 44.dp else 50.dp).padding(start = 16.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(
        title, Modifier.weight(1f).semantics { heading() },
        style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
    )
    action()
}

@Composable
private fun NoSubscriptions(onFind: () -> Unit, onImport: () -> Unit, onAdd: (() -> Unit)? = null) {
    Empty(stringResource(R.string.empty_title), stringResource(R.string.empty_body)) {
        EmptyAction(R.drawable.ic_search, stringResource(R.string.find_shows), onClick = onFind)
        EmptyAction(R.drawable.ic_upload_file, stringResource(R.string.import_subscriptions), main = false, onClick = onImport)
        if (onAdd != null) EmptyAction(R.drawable.ic_add_link, stringResource(R.string.add_by_rss), main = false, onClick = onAdd)
    }
}

@Composable
private fun Carousel(shows: List<HomeShow>, compact: Boolean, onMore: () -> Unit, onShow: (String) -> Unit) {
    Column {
        HomeHeading(stringResource(R.string.subscriptions), compact) {
            TextButton(onClick = onMore) { Text(stringResource(R.string.see_all)) }
        }
        LazyRow(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = if (compact) 12.dp else 18.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 8.dp),
        ) {
            items(shows, key = { it.show.id }) { (show, hasNew) ->
                val label = if (hasNew) stringResource(R.string.has_new, show.title) else show.title
                Box(
                    Modifier.clickable(role = Role.Button) { onShow(show.feedUrl) }.semantics { contentDescription = label },
                ) {
                    Artwork(show.imageUrl, if (compact) 56.dp else 84.dp)
                    if (hasNew) {
                        Box(
                            Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(17.dp)
                                .background(MaterialTheme.colorScheme.surface, CircleShape).padding(3.dp)
                                .background(MaterialTheme.colorScheme.error, CircleShape),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SubscriptionsScreen(
    shows: List<Show>?,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onFind: () -> Unit,
    onImport: () -> Unit,
    onShow: (feedUrl: String) -> Unit,
    onMenu: (Long) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.subscriptions), onBack) {
            IconAction(R.drawable.ic_add_link, stringResource(R.string.add_by_rss), onClick = onAdd)
            MoreMenu { close ->
                MenuItem(R.drawable.ic_upload_file, stringResource(R.string.import_subscriptions)) { close(); onImport() }
            }
        }
        if (shows == null) return@Column
        if (shows.isEmpty()) {
            NoSubscriptions(onFind, onImport)
            return@Column
        }
        LazyVerticalGrid(GridCells.Adaptive(120.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 11.dp)) {
            items(shows, key = { it.id }) { show ->
                Column(Modifier.height(189.dp).clickable { onShow(show.feedUrl) }.padding(horizontal = 11.dp)) {
                    Box {
                        Artwork(show.imageUrl, 114.dp)
                        TileMenu(show.title, Modifier.align(Alignment.TopEnd)) { onMenu(show.id) }
                    }
                    Text(
                        show.title,
                        Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Dots on a dark disc, so they show on any cover. The disc is 28 dp wide, inside a 48 dp touch area. */
@Composable
private fun TileMenu(title: String, modifier: Modifier, onClick: () -> Unit) = IconButton(onClick, modifier.offset(7.dp, (-7).dp)) {
    Box(Modifier.size(28.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.options_for, title), Modifier.size(20.dp), Color.White)
    }
}

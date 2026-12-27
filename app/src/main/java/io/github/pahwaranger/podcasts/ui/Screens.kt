package io.github.pahwaranger.podcasts.ui

import androidx.annotation.DrawableRes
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Show

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    home: HomeState?,
    actions: EpisodeActions,
    refreshing: Boolean,
    now: Long,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onMore: () -> Unit,
    onFind: () -> Unit,
    onImport: () -> Unit,
    onShow: (feedUrl: String) -> Unit,
    onEpisode: (Long) -> Unit,
    onUnplayed: (Long) -> Unit,
    onShowCompleted: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        MainBar(onSettings)
        if (home == null) return@Column
        if (home.shows.isEmpty()) {
            NoSubscriptions(onFind, onImport)
            return@Column
        }
        PullToRefreshBox(refreshing, onRefresh, Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().testTag("feed")) {
                item(key = "shows") { Carousel(home.shows, actions.compact, onMore, onShow) }
                items(home.episodes, key = { it.episode.id }) { row ->
                    EpisodeCard(
                        row, actions.status(row.episode.id), now,
                        onShow = { onShow(row.showFeedUrl) },
                        onOpen = { onEpisode(row.episode.id) },
                        onUnplayed = { onUnplayed(row.episode.id) },
                    )
                }
                if (home.episodes.isEmpty() && !refreshing) {
                    item(key = "caught-up") {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Empty(stringResource(R.string.caught_up_title), stringResource(R.string.caught_up_body)) {
                            if (home.completedHidden) {
                                EmptyAction(null, stringResource(R.string.show_completed), main = false, onClick = onShowCompleted)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoSubscriptions(onFind: () -> Unit, onImport: () -> Unit) {
    Empty(stringResource(R.string.empty_title), stringResource(R.string.empty_body)) {
        EmptyAction(R.drawable.ic_search, stringResource(R.string.find_shows), onClick = onFind)
        EmptyAction(R.drawable.ic_upload_file, stringResource(R.string.import_subscriptions), main = false, onClick = onImport)
    }
}

@Composable
private fun Carousel(shows: List<HomeShow>, compact: Boolean, onMore: () -> Unit, onShow: (String) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().height(if (compact) 44.dp else 50.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.subscriptions),
                Modifier.weight(1f).semantics { heading() },
                style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
            )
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
fun LibraryScreen(
    onSettings: () -> Unit, onSubscriptions: () -> Unit, onQueue: () -> Unit, onDownloads: () -> Unit, onHistory: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        MainBar(onSettings)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LibraryRow(R.drawable.ic_subscriptions, stringResource(R.string.subscriptions), onSubscriptions)
        LibraryRow(R.drawable.ic_playlist_add, stringResource(R.string.queue), onQueue)
        LibraryRow(R.drawable.ic_arrow_circle_down, stringResource(R.string.downloads), onDownloads)
        LibraryRow(R.drawable.ic_history, stringResource(R.string.history), onHistory)
    }
}

@Composable
private fun LibraryRow(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(62.dp).clickable(onClick = onClick).padding(horizontal = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        val tint = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(painterResource(icon), null, tint = tint)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = tint)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun SubscriptionsScreen(
    shows: List<Show>?,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onFind: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    onShow: (feedUrl: String) -> Unit,
    onMenu: (Long) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.subscriptions), onBack) {
            IconAction(R.drawable.ic_add_link, stringResource(R.string.add_by_rss), onClick = onAdd)
            MoreMenu { close ->
                MenuItem(R.drawable.ic_upload_file, stringResource(R.string.import_subscriptions)) { close(); onImport() }
                MenuItem(R.drawable.ic_settings, stringResource(R.string.settings)) { close(); onSettings() }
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

package io.github.pahwaranger.podcasts.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.ALL_EPISODES
import io.github.pahwaranger.podcasts.data.BACKUP_BYTES
import io.github.pahwaranger.podcasts.data.Contents
import io.github.pahwaranger.podcasts.data.EPISODE_LIMITS
import io.github.pahwaranger.podcasts.data.Older
import kotlin.math.roundToInt

@Composable
fun sizeLabel(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/**
 * How large the database is, and how many episodes of each show it holds.
 *
 * Everything on the page shows what you choose at once. It only counts once you say so, if episodes would go.
 */
@Composable
fun DatabaseSizeScreen(
    contents: Contents?, older: Older?, auto: Boolean, limit: Int, autoLimit: () -> Int,
    onBack: () -> Unit, onAuto: (Boolean) -> Unit, onLimit: (Int) -> Unit,
) {
    // What you chose and haven't confirmed, which turns Auto on if it isn't from the slider.
    var chosen by rememberSaveable { mutableStateOf<Int?>(null) }
    var choseAuto by rememberSaveable { mutableStateOf(false) }
    val shown = chosen ?: limit
    fun drop() {
        chosen = null
        choseAuto = false
    }
    fun confirm() {
        if (choseAuto) onAuto(true) else chosen?.let(onLimit)
        drop()
    }
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.database_size), onBack)
        if (contents == null || older == null) return@Column
        val over = contents.over(shown)
        val going = if (shown < limit) older.count(shown) else 0
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("database-size")) {
            item(key = "size") {
                Size(contents.bytes(shown), now = contents.bytes(limit).takeIf { going > 0 })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item(key = "limit") {
                Section(R.string.episodes_to_keep)
                SwitchRow(
                    stringResource(R.string.auto), auto || choseAuto,
                    onChange = { on ->
                        drop()
                        if (!on) {
                            if (auto) onAuto(false)
                        } else {
                            val found = autoLimit()
                            if (found < limit && older.count(found) > 0) {
                                chosen = found
                                choseAuto = true
                            } else {
                                onAuto(true)
                            }
                        }
                    },
                    detail = stringResource(R.string.auto_limit_body, sizeLabel(BACKUP_BYTES)),
                )
                LimitSlider(shown, enabled = !auto && !choseAuto, onDrag = { chosen = it }) {
                    val now = chosen
                    if (now != null && (now >= limit || older.count(now) == 0)) confirm()
                }
            }
            if (over.isNotEmpty()) item(key = "over") {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    pluralStringResource(R.plurals.over_limit, over.size, over.size),
                    Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(R.string.over_limit_body), Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
            items(over, key = { it.showId }) { show ->
                SettingRow(
                    show.title, stringResource(if (going > 0) R.string.keep_of else R.string.kept_of, shown, show.stored + show.leftOut),
                    before = { Artwork(show.imageUrl, 40.dp, corner = 4.dp) },
                )
            }
        }
        if (going > 0) ConfirmBar(going, onCancel = ::drop, onDelete = ::confirm)
    }
}

/** Stays in sight while you try other limits. */
@Composable
private fun ConfirmBar(going: Int, onCancel: () -> Unit, onDelete: () -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 12.dp)) {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
            Text(pluralStringResource(R.plurals.delete_older, going, going), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.delete_older_body), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
            OutlinedButton(onCancel) { Text(stringResource(R.string.cancel)) }
            Button(onDelete) { Text(stringResource(R.string.delete)) }
        }
    }
}

/** [now] is how large it is as long as you haven't confirmed a smaller size. */
@Composable
private fun Size(bytes: Long, now: Long?) {
    val colors = MaterialTheme.colorScheme
    val tooBig = bytes >= BACKUP_BYTES
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 20.dp)) {
        Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
            Text(
                sizeLabel(bytes), Modifier.alignByBaseline(), if (tooBig) colors.error else colors.onSurface,
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 32.sp, lineHeight = 40.sp),
            )
            Text(
                if (now == null) stringResource(R.string.of_size, sizeLabel(BACKUP_BYTES))
                else stringResource(R.string.of_size_now, sizeLabel(BACKUP_BYTES), sizeLabel(now)),
                Modifier.alignByBaseline(), colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Box(Modifier.padding(top = 8.dp, bottom = 12.dp).fillMaxWidth().height(8.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
            @Composable fun Part(bytes: Long, color: Color) =
                Box(Modifier.fillMaxWidth((bytes.toFloat() / BACKUP_BYTES).coerceIn(0f, 1f)).fillMaxHeight().background(color, CircleShape))
            if (now != null) Part(now, colors.primary.copy(alpha = 0.4f))
            Part(bytes, if (tooBig) colors.error else colors.primary)
        }
        Text(
            if (tooBig) stringResource(R.string.backup_too_big) else stringResource(R.string.backup_fits, sizeLabel(BACKUP_BYTES)),
            color = if (tooBig) colors.error else colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Each step is one of [EPISODE_LIMITS], so the small ones are as easy to hit as the large ones. */
@Composable
private fun LimitSlider(limit: Int, enabled: Boolean, onDrag: (Int) -> Unit, onDone: () -> Unit) {
    val title = stringResource(R.string.newest_per_podcast)
    val label = limitLabel(limit)
    Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp)) {
        Row(Modifier.clearAndSetSemantics {}, Arrangement.spacedBy(16.dp)) {
            Text(title, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.bodyMedium)
            Text(label, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium)
        }
        Slider(
            EPISODE_LIMITS.indexOf(limit).coerceAtLeast(0).toFloat(),
            onValueChange = { onDrag(EPISODE_LIMITS[it.roundToInt()]) },
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = label
            },
            enabled = enabled,
            valueRange = 0f..EPISODE_LIMITS.lastIndex.toFloat(),
            steps = EPISODE_LIMITS.size - 2,
            onValueChangeFinished = onDone,
            colors = SliderDefaults.colors(
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
                disabledActiveTickColor = Color.Transparent, disabledInactiveTickColor = Color.Transparent,
            ),
        )
        Box(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            for (mark in listOf(EPISODE_LIMITS.first(), 100, ALL_EPISODES)) {
                val place = EPISODE_LIMITS.indexOf(mark).toFloat() / EPISODE_LIMITS.lastIndex
                Text(
                    limitLabel(mark), Modifier.align(BiasAlignment(2 * place - 1, 0f)), MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun limitLabel(limit: Int) = if (limit == ALL_EPISODES) stringResource(R.string.all) else stringResource(R.string.number, limit)

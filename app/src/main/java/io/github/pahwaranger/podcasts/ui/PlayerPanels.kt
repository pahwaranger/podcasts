package io.github.pahwaranger.podcasts.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.playback.FASTEST_ON_SPEAKER
import io.github.pahwaranger.podcasts.playback.Sleep
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the bottom row of the player shows and changes. */
class PlayerControls(
    val skipBack: Int,
    val skipForward: Int,
    val speed: Float,
    /** A speaker is playing. It has a lower top speed, and can't trim silence. */
    val casting: Boolean,
    val trimSilence: Boolean,
    /** The download of the episode in the player, which knows how much trimming saves. */
    val download: Download?,
    /** How much of that download has been measured, from 0 to 1, or null if it isn't being measured right now. */
    val measured: Float?,
    val sleep: Sleep?,
    /** The clock that [Sleep.After] is on. */
    val clock: () -> Long,
    val onSpeed: (Float) -> Unit,
    val onTrimSilence: (Boolean) -> Unit,
    val onSleepAfter: (minutes: Int) -> Unit,
    val onSleepAtEnd: () -> Unit,
    val onSleepOff: () -> Unit,
    val onMore: () -> Unit,
)

/** What can take the artwork's place in the player. */
enum class PlayerPanel { SPEED, SLEEP }

/** Speed, sleep timer and more. The first two turn blue when they are doing something. */
@Composable
fun ControlsRow(controls: PlayerControls, onOpen: (PlayerPanel) -> Unit) {
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.padding(top = 22.dp).width(362.dp), Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        val speed = stringResource(R.string.speed, controls.speed)
        val speedLabel = "${stringResource(R.string.playback_speed)}, $speed"
        Box(
            Modifier.size(56.dp, 48.dp).clip(CircleShape).clickable(role = Role.Button) { onOpen(PlayerPanel.SPEED) }
                .clearAndSetSemantics { contentDescription = speedLabel },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                speed, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                color = if (controls.speed != 1f || (controls.trimSilence && !controls.casting)) on else off,
            )
        }
        val left = sleepLabel(controls)
        val sleepLabel = listOfNotNull(stringResource(R.string.sleep_timer), left).joinToString()
        Row(
            Modifier.height(48.dp).widthIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) { onOpen(PlayerPanel.SLEEP) }
                .clearAndSetSemantics { contentDescription = sleepLabel }.padding(horizontal = 12.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_bedtime), null, tint = if (left == null) off else on)
            if (left != null) Text(left, style = MaterialTheme.typography.titleSmall, color = on)
        }
        IconButton(controls.onMore, Modifier.padding(horizontal = 4.dp)) {
            Icon(painterResource(R.drawable.ic_more_horiz), stringResource(R.string.more_options), tint = off)
        }
    }
}

/** What is left on the sleep timer, in minutes and then seconds. */
@Composable
private fun sleepLabel(controls: PlayerControls): String? {
    val sleep = controls.sleep
    val now by produceState(controls.clock(), sleep) {
        while (sleep is Sleep.After) {
            value = controls.clock()
            delay(1_000)
        }
    }
    return when (sleep) {
        null -> null
        Sleep.EndOfEpisode -> stringResource(R.string.sleep_end)
        is Sleep.After -> {
            val seconds = ((sleep.at - now).coerceAtLeast(0) + 999) / 1_000
            if (seconds <= 60) clock(seconds * 1_000) else stringResource(R.string.minutes, ((seconds + 59) / 60).toInt())
        }
    }
}

/** The rest of the player, faded while a panel is open. Touching it closes the panel. */
@Composable
fun Behind(covered: Boolean, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box {
        Column(
            if (covered) Modifier.fillMaxWidth().alpha(0.28f).clearAndSetSemantics {} else Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally, content = content,
        )
        if (covered) Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, onClick = onClick).clearAndSetSemantics {})
    }
}

/** Tenths, from 0.5 to 3.0. */
private const val SLOWEST = 5
private const val FASTEST = 30
private val PRESETS = listOf(8, 10, 12, 15, 20)

@Composable
fun SpeedPanel(controls: PlayerControls, onClose: () -> Unit) {
    val fastest = if (controls.casting) (FASTEST_ON_SPEAKER * 10).roundToInt() else FASTEST
    val trimming = controls.trimSilence && !controls.casting
    Panel(stringResource(R.string.playback_speed), onClose) {
        SpeedPicker(controls.speed, controls.onSpeed, Modifier.padding(top = 18.dp), fastest, gap = 16.dp)
        val shape = RoundedCornerShape(8.dp)
        Row(
            Modifier.padding(top = 14.dp).heightIn(min = 48.dp).clip(shape)
                .toggleable(trimming, enabled = !controls.casting, role = Role.Switch, onValueChange = controls.onTrimSilence).padding(vertical = 6.dp)
                .alpha(if (controls.casting) 0.38f else 1f)
                .background(if (trimming) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, shape)
                .border(1.dp, MaterialTheme.colorScheme.outline, shape).heightIn(min = 36.dp).padding(horizontal = 16.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (trimming) R.drawable.ic_check else R.drawable.ic_fast_forward), null, Modifier.size(20.dp),
                MaterialTheme.colorScheme.primary,
            )
            Text(stringResource(R.string.trim_silence), style = MaterialTheme.typography.labelLarge)
        }
        Text(
            if (controls.casting) stringResource(R.string.trim_only_here) else savingLabel(controls), Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp), MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        )
    }
}

/** The chosen speed over a dial for any speed, and buttons for the usual ones. */
@Composable
fun SpeedPicker(speed: Float, onSpeed: (Float) -> Unit, modifier: Modifier = Modifier, fastest: Int = FASTEST, gap: Dp = 8.dp) {
    val tenths = (speed * 10).roundToInt().coerceIn(SLOWEST, fastest)
    val value = stringResource(R.string.speed, tenths / 10f)
    val dial = rememberDialState(tenths - SLOWEST)
    val scope = rememberCoroutineScope()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        DialValue(value)
        Dial(
            dial, fastest - SLOWEST + 1, stringResource(R.string.playback_speed), value,
            label = { if ((it + SLOWEST) % 5 == 0) "%.1f".format((it + SLOWEST) / 10f) else null },
        ) { onSpeed((it + SLOWEST) / 10f) }
        Row(Modifier.padding(top = 24.dp), Arrangement.spacedBy(gap)) {
            for (preset in PRESETS) {
                val chosen = preset == tenths
                val colors = MaterialTheme.colorScheme
                Box(
                    // Smaller where five of them don't fit.
                    Modifier.weight(1f, fill = false).widthIn(max = 48.dp).aspectRatio(1f).clip(CircleShape)
                        .background(if (chosen) colors.secondaryContainer else Color.Transparent)
                        .border(1.dp, colors.outline, CircleShape)
                        .selectable(chosen, role = Role.RadioButton) {
                            onSpeed(preset / 10f)
                            scope.launch { dial.goTo(preset - SLOWEST) }
                        },
                    contentAlignment = Alignment.Center,
                ) { Text("%.1f".format(preset / 10f), style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false) }
            }
        }
    }
}

/** What a dial is set to, and the pointer to its mark. */
@Composable
private fun DialValue(value: String) {
    Text(value, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.headlineSmall)
    Box(Modifier.padding(top = 8.dp, bottom = 8.dp).size(2.dp, 8.dp).background(MaterialTheme.colorScheme.primary))
}

/** How much trimming saves, or would save, at the chosen speed. Until that is known, says what it is waiting for. */
@Composable
private fun savingLabel(controls: PlayerControls): String = when (controls.download?.state) {
    null, DownloadState.FAILED, DownloadState.NO_SPACE -> stringResource(R.string.saving_not_downloaded)
    DownloadState.WAITING -> stringResource(R.string.saving_after_download)
    DownloadState.DONE -> {
        val saved = savedMs(controls.download.trimmedMs, controls.speed)
        when {
            controls.download.trimmedMs == null ->
                if (controls.measured == null) stringResource(R.string.saving_measuring)
                else stringResource(R.string.saving_measuring_at, (controls.measured * 100).roundToInt())
            saved == null -> ""
            else -> stringResource(if (controls.trimSilence) R.string.saves_here else R.string.would_save_here, savedLabel(saved))
        }
    }
}

/** Minutes between two marks on the sleep timer's dial, which goes up to two hours. */
private const val SLEEP_STEP = 5
private const val SLEEP_MARKS = 24

@Composable
fun SleepPanel(controls: PlayerControls, onClose: () -> Unit) {
    var mark by rememberSaveable { mutableIntStateOf(30 / SLEEP_STEP - 1) }
    val dial = rememberDialState(mark)
    val minutes = (mark + 1) * SLEEP_STEP
    val length = stringResource(R.string.minutes, minutes)
    Panel(stringResource(R.string.sleep_timer), onClose) {
        Spacer(Modifier.height(18.dp))
        DialValue(length)
        Dial(
            dial, SLEEP_MARKS, stringResource(R.string.sleep_timer), length,
            label = { if (it % 5 == 0) "${(it + 1) * SLEEP_STEP}" else null },
        ) { mark = it }
        val shape = RoundedCornerShape(8.dp)
        val outline = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        val plain = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
        OutlinedButton(
            { controls.onSleepAtEnd(); onClose() }, Modifier.padding(top = 24.dp), shape = shape, colors = plain, border = outline,
        ) { Text(stringResource(R.string.end_of_episode)) }
        Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(12.dp)) {
            Button({ controls.onSleepAfter(minutes); onClose() }, shape = shape) {
                Icon(painterResource(R.drawable.ic_play_arrow), null, Modifier.padding(end = 8.dp).size(20.dp))
                Text(stringResource(R.string.start))
            }
            if (controls.sleep != null) {
                OutlinedButton({ controls.onSleepOff(); onClose() }, shape = shape, colors = plain, border = outline) {
                    Text(stringResource(R.string.turn_off))
                }
            }
        }
    }
}

/** As tall as the artwork and the row under the player, so the sheet stays the same size on most phones. */
@Composable
private fun Panel(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 385.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.bodyLarge)
    content()
    TextButton(onClose, Modifier.padding(top = 8.dp)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Icon(painterResource(R.drawable.ic_close), null, Modifier.padding(end = 10.dp).size(20.dp))
            Text(stringResource(R.string.close))
        }
    }
}

private val MARK_WIDTH = 28.dp

/** Where a dial is, counted in marks from its start. */
class DialState(val list: LazyListState) {
    /** True while the dial turns by itself, when the marks it passes mean nothing. */
    var turning by mutableStateOf(false)
        private set

    val mark: Int
        get() {
            val width = list.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: return list.firstVisibleItemIndex
            return list.firstVisibleItemIndex + (list.firstVisibleItemScrollOffset.toFloat() / width).roundToInt()
        }

    suspend fun goTo(mark: Int) {
        turning = true
        try { list.animateScrollToItem(mark) } finally { turning = false }
    }
}

@Composable
private fun rememberDialState(start: Int): DialState {
    val list = rememberLazyListState(start)
    return remember(list) { DialState(list) }
}

/** A strip of marks to drag past the pointer in the middle. Screen readers get a slider. */
@Composable
private fun Dial(
    state: DialState, marks: Int, name: String, value: String, label: (Int) -> String?, onMark: (Int) -> Unit,
) {
    val report by rememberUpdatedState(onMark)
    val scope = rememberCoroutineScope()
    LaunchedEffect(state) {
        snapshotFlow { if (state.turning) null else state.mark }.collect { if (it != null) report(it) }
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = name
            stateDescription = value
            progressBarRangeInfo = ProgressBarRangeInfo(state.mark.toFloat(), 0f..(marks - 1).toFloat(), marks - 2)
            setProgress { target ->
                val mark = target.roundToInt().coerceIn(0, marks - 1)
                report(mark)
                scope.launch { state.goTo(mark) }
                true
            }
        },
    ) {
        val colors = MaterialTheme.colorScheme
        LazyRow(
            Modifier.fillMaxWidth().height(66.dp)
                // Fades the marks out towards both ends.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val fade = Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.12f), 0.45f to Color.Black, 0.55f to Color.Black, 1f to Color.Black.copy(alpha = 0.12f))
                    drawRect(fade, blendMode = BlendMode.DstIn)
                },
            state.list,
            contentPadding = PaddingValues(horizontal = (maxWidth - MARK_WIDTH) / 2),
            flingBehavior = rememberSnapFlingBehavior(state.list),
        ) {
            items(marks) { mark ->
                Column(Modifier.width(MARK_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(2.dp, 40.dp).background(colors.onSurface))
                    label(mark)?.let {
                        Text(
                            it, Modifier.padding(top = 7.dp).wrapContentWidth(unbounded = true), maxLines = 1,
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

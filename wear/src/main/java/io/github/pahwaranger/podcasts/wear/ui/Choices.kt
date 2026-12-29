package io.github.pahwaranger.podcasts.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import io.github.pahwaranger.podcasts.ui.minutesOf
import io.github.pahwaranger.podcasts.watch.Now
import io.github.pahwaranger.podcasts.wear.R
import io.github.pahwaranger.podcasts.wear.Saving
import io.github.pahwaranger.podcasts.wear.WatchModel
import io.github.pahwaranger.podcasts.wear.connectHeadphones
import kotlin.math.roundToInt

@Composable
fun MoreScreen(model: WatchModel, go: (String) -> Unit) {
    val now by model.now.collectAsStateWithLifecycle()
    val here by model.here.collectAsStateWithLifecycle()
    val current = now ?: return
    ListScreen {
        heading(R.string.more)
        item(key = "where") {
            Row(
                stringResource(R.string.playing_on), stringResource(if (here) R.string.this_watch else R.string.phone),
                { SymbolOf(if (here) R.drawable.ic_watch else R.drawable.ic_phone) },
            ) { go(PLAY_ON) }
        }
        item(key = "sleep") { Row(stringResource(R.string.sleep_timer), sleepLabel(current), { SymbolOf(R.drawable.ic_bedtime) }) { go(SLEEP) } }
        item(key = "episode") { Row(stringResource(R.string.episode_details), "", { SymbolOf(R.drawable.ic_podcasts) }) { go(episodeRoute(current.episode.id)) } }
        item(key = "speed") {
            Row(stringResource(R.string.speed), stringResource(R.string.speed_value, current.speed), { SymbolOf(R.drawable.ic_fast_forward) }) { go(SPEED) }
        }
    }
}

@Composable
private fun sleepLabel(now: Now): String {
    val at = now.sleepAt
    return when {
        now.sleepAtEnd -> stringResource(R.string.end_of_episode)
        at != null -> stringResource(R.string.minutes_left, minutesOf(at - System.currentTimeMillis()))
        else -> stringResource(R.string.off)
    }
}

@Composable
fun PlayOnScreen(model: WatchModel, onChosen: () -> Unit) {
    val now by model.now.collectAsStateWithLifecycle()
    val here by model.here.collectAsStateWithLifecycle()
    val state = stringResource(if (now?.playing == true) R.string.playing_now else R.string.chosen_now)
    ListScreen {
        heading(R.string.play_on)
        for (watch in listOf(false, true)) item(key = watch) {
            val chosen = here == watch
            Row(
                stringResource(if (watch) R.string.this_watch else R.string.phone),
                if (chosen) state else if (watch) stringResource(R.string.with_headphones) else "",
                { SymbolOf(if (watch) R.drawable.ic_watch else R.drawable.ic_phone) },
                if (chosen) currentColors() else ButtonDefaults.filledTonalButtonColors(),
                end = { if (chosen) SymbolOf(R.drawable.ic_check) },
            ) {
                model.moveTo(watch)
                onChosen()
            }
        }
        item(key = "note") { Note(stringResource(R.string.picks_up)) }
    }
}

@Composable
fun SpeedScreen(model: WatchModel) {
    val now by model.now.collectAsStateWithLifecycle()
    val current = now ?: return
    val tenths = (current.speed * 10).roundToInt()
    fun set(new: Int) = model.setSpeed(new.coerceIn(5, 30) / 10f)
    Stepper(
        stringResource(R.string.speed), stringResource(R.string.speed_value, current.speed), "",
        stringResource(R.string.slower) to { set(tenths - 1) }, stringResource(R.string.faster) to { set(tenths + 1) },
    ) { fit ->
        SwitchButton(
            current.trimSilence, model::setTrimSilence, Modifier.align(Alignment.Center).offset(y = 46.dp * fit).padding(horizontal = if (fit < 1) 10.dp else 28.dp).fillMaxWidth(),
        ) { Text(stringResource(R.string.trim_silence), style = MaterialTheme.typography.labelMedium, maxLines = 1) }
    }
}

@Composable
fun SleepScreen(model: WatchModel, onDone: () -> Unit) {
    val now by model.now.collectAsStateWithLifecycle()
    var minutes by rememberSaveable { mutableIntStateOf(30) }
    val on = now?.run { sleepAtEnd || sleepAt != null } == true
    Stepper(
        stringResource(R.string.sleep_timer), "$minutes", " min",
        stringResource(R.string.less_time) to { minutes = (minutes - 5).coerceAtLeast(5) },
        stringResource(R.string.more_time) to { minutes = (minutes + 5).coerceAtMost(120) },
    ) { fit ->
        // With a timer on, the way to turn it off matters more than stopping at the end.
        Pill(
            stringResource(if (on) R.string.turn_off else R.string.end_of_episode),
            Modifier.align(Alignment.Center).offset(y = 32.dp * fit).padding(horizontal = if (fit < 1) 20.dp else 34.dp).fillMaxWidth().height(40.dp * fit), main = false,
        ) {
            if (on) model.sleepAfter(0) else model.sleepAtEnd()
            onDone()
        }
        Pill(stringResource(R.string.start), Modifier.align(Alignment.Center).offset(y = 77.dp * fit).size(94.dp * fit, 40.dp * fit), main = true) {
            model.sleepAfter(minutes)
            onDone()
        }
    }
}

@Composable
private fun Pill(text: String, modifier: Modifier, main: Boolean, onClick: () -> Unit) = Button(
    onClick, modifier, contentPadding = PaddingValues(horizontal = 8.dp),
    colors = if (main) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
) { Text(text, Modifier.weight(1f).align(Alignment.CenterVertically), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, maxLines = 1) }

/** A value with a button on each side, and something else below. */
@Composable
private fun Stepper(title: String, value: String, unit: String, less: Pair<String, () -> Unit>, more: Pair<String, () -> Unit>, below: @Composable BoxScope.(fit: Float) -> Unit) {
    ScreenScaffold(scrollIndicator = null, contentPadding = PaddingValues(0.dp)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Drawn for a big watch. A small one has the same parts closer together.
            val fit = (maxHeight.value / 225).coerceAtMost(1f)
            Text(title, Modifier.align(Alignment.Center).offset(y = (-72).dp * fit), style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.align(Alignment.Center).offset(y = (-24).dp * fit).padding(horizontal = 10.dp).fillMaxWidth(),
                Arrangement.SpaceBetween, Alignment.CenterVertically,
            ) {
                StepButton(R.drawable.ic_remove, less, 50.dp * fit)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(value, Modifier.alignByBaseline(), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                    if (unit.isNotEmpty()) Text(unit, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                StepButton(R.drawable.ic_add, more, 50.dp * fit)
            }
            below(fit)
        }
    }
}

@Composable
private fun StepButton(icon: Int, action: Pair<String, () -> Unit>, size: Dp) = FilledTonalIconButton(
    action.second, Modifier.size(size),
    colors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ),
) { Icon(painterResource(icon), action.first, Modifier.size(24.dp)) }

@Composable
fun HeadphonesScreen() {
    val context = LocalContext.current
    Notice(stringResource(R.string.connect_headphones), stringResource(R.string.connect_headphones_body), { SymbolOf(R.drawable.ic_headphones, size = 40.dp) }) {
        Pill(stringResource(R.string.connect), Modifier.padding(top = 8.dp).size(108.dp, 44.dp), main = true) { connectHeadphones(context) }
    }
}

@Composable
fun SavingScreen(saving: Saving?) {
    if (saving == null) return
    Notice(
        stringResource(R.string.saving_queue), stringResource(R.string.saving_queue_body),
        {
            Box(Modifier.size(72.dp), Alignment.Center) {
                CircularProgressIndicator({ (saving.done + 0.5f) / saving.total.coerceAtLeast(1) }, Modifier.fillMaxSize(), strokeWidth = 5.dp)
                Text(stringResource(R.string.saving_count, (saving.done + 1).coerceAtMost(saving.total), saving.total), style = MaterialTheme.typography.titleMedium)
            }
        },
    )
}

@Composable
fun NothingSaved() =
    Notice(stringResource(R.string.nothing_saved), stringResource(R.string.nothing_saved_body), { SymbolOf(R.drawable.ic_playlist_play, size = 38.dp) })

@Composable
fun NoPhone() = Notice(stringResource(R.string.no_phone), stringResource(R.string.no_phone_body), { SymbolOf(R.drawable.ic_phone, size = 38.dp) })

@Composable
private fun Notice(title: String, body: String, picture: @Composable () -> Unit, action: @Composable () -> Unit = {}) {
    ScreenScaffold(scrollIndicator = null, contentPadding = PaddingValues(0.dp)) {
        Column(
            Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 14.dp),
            Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            picture()
            Text(title, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            action()
        }
    }
}

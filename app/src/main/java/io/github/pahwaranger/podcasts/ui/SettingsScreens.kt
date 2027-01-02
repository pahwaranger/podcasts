package io.github.pahwaranger.podcasts.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pahwaranger.podcasts.Covers
import io.github.pahwaranger.podcasts.Layout
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.Setting
import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.Storage
import io.github.pahwaranger.podcasts.Theme
import io.github.pahwaranger.podcasts.data.ALL_EPISODES
import io.github.pahwaranger.podcasts.data.BACKUP_BYTES
import io.github.pahwaranger.podcasts.data.Contents
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.update.UpdateState
import io.github.pahwaranger.podcasts.update.UpdateStep
import io.github.pahwaranger.podcasts.update.Updater
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    settings: Settings, shows: List<Show>, downloaded: Int, downloadedBytes: Long, storage: Storage?, hasWatch: Boolean, updater: Updater, version: String, contents: StateFlow<Contents?>, onDatabaseSize: () -> Unit, onDownloads: () -> Unit, onAutoDownloading: () -> Unit,
    onImport: () -> Unit, onExport: () -> Unit, showUpdate: Boolean, onUpdateShown: () -> Unit,
) {
    val all by settings.autoDownloadAll.flow.collectAsStateWithLifecycle()
    val queue by settings.autoDownloadQueue.flow.collectAsStateWithLifecycle()
    val playNext by settings.playNext.flow.collectAsStateWithLifecycle()
    val trimSilence by settings.trimSilence.flow.collectAsStateWithLifecycle()
    val update by updater.state.collectAsStateWithLifecycle()
    LaunchedEffect(updater) { updater.check() }
    if (update.updating) KeepScreenOn()
    val scroll = rememberScrollState()
    // Updates are in the last section.
    if (showUpdate) {
        LaunchedEffect(scroll) {
            scroll.scrollTo(snapshotFlow { scroll.maxValue }.first { it != Int.MAX_VALUE })
            onUpdateShown()
        }
    }
    Column(Modifier.fillMaxSize()) {
        MainBar(stringResource(R.string.settings))
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            if (update.available != null) {
                val scope = rememberCoroutineScope()
                UpdateHint { scope.launch { scroll.animateScrollTo(scroll.maxValue) } }
            }
            Section(R.string.downloads)
            SettingRow(
                stringResource(R.string.downloaded_episodes), downloadedLabel(downloaded, downloadedBytes, storage),
                Modifier.clickable(onClick = onDownloads),
            )
            val on = shows.count { it.autoDownload }
            SettingRow(
                stringResource(R.string.auto_downloading),
                listOfNotNull(
                    if (all) stringResource(R.string.auto_downloading_all)
                    else if (on > 0) pluralStringResource(R.plurals.auto_downloading_on, shows.size, on, shows.size) else null,
                    if (queue) stringResource(R.string.auto_downloading_queue) else null,
                ).joinToString("\n").ifEmpty { stringResource(R.string.off) },
                Modifier.clickable(onClick = onAutoDownloading),
            )
            ChoiceRow(R.string.remove_completed, settings.keepCompletedDays, listOf(1, 7, Settings.FOREVER)) { daysLabel(it) }
            ChoiceRow(R.string.remove_unfinished, settings.keepUnfinishedDays, listOf(30, 90, Settings.FOREVER)) { daysLabel(it) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (hasWatch) {
                val keep by settings.keepOnWatch.flow.collectAsStateWithLifecycle()
                Section(R.string.watch)
                SwitchRow(stringResource(R.string.keep_on_watch), keep, settings.keepOnWatch::set, stringResource(R.string.keep_on_watch_body))
                if (keep) ChoiceRow(R.string.watch_episodes, settings.watchEpisodes, listOf(3, 5, 10)) { stringResource(R.string.next_episodes, it) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            Section(R.string.playback)
            SpeedRow(settings.speed)
            SwitchRow(stringResource(R.string.trim_silence), trimSilence, settings.trimSilence::set, stringResource(R.string.trim_silence_body))
            ChoiceRow(R.string.skip_back, settings.skipBackSeconds, listOf(5, 10, 30)) { secondsLabel(it) }
            ChoiceRow(R.string.skip_forward, settings.skipForwardSeconds, listOf(10, 30)) { secondsLabel(it) }
            SwitchRow(stringResource(R.string.play_next), playNext, settings.playNext::set, stringResource(R.string.play_next_body))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Section(R.string.appearance)
            ChoiceRow(R.string.theme, settings.theme, Theme.entries) { themeLabel(it) }
            ChoiceRow(R.string.layout, settings.layout, Layout.entries, { layoutBody(it) }) { layoutLabel(it) }
            ChoiceRow(R.string.covers, settings.covers, Covers.entries, { coversBody(it) }) { coversLabel(it) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Section(R.string.about)
            AppUpdates(updater, version, update)
            val context = LocalContext.current
            SettingRow(
                stringResource(R.string.release_notes), stringResource(R.string.release_notes_body),
                Modifier.clickable { context.openLink(Updater.RELEASE_NOTES.toUri()) },
            )
            Subscriptions(onImport, onExport, canExport = shows.isNotEmpty())
            DatabaseSize(settings, contents, onDatabaseSize)
        }
    }
}

/** How many downloads there are, the space they take up and what is left, which is red when there is little. */
@Composable
private fun downloadedLabel(count: Int, bytes: Long, storage: Storage?): AnnotatedString {
    val context = LocalContext.current
    return buildAnnotatedString {
        append(pluralStringResource(R.plurals.episodes, count, count))
        if (bytes > 0) append(DOT + Formatter.formatShortFileSize(context, bytes))
        if (storage != null) {
            append(DOT)
            withStyle(SpanStyle(color = if (storage.nearlyFull) MaterialTheme.colorScheme.error else Color.Unspecified)) {
                append(stringResource(R.string.free_on_phone, Formatter.formatShortFileSize(context, storage.free)))
            }
        }
    }
}

/** Says what the dot on the Settings tab is for, and leads to the update at the end. */
@Composable
private fun UpdateHint(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Badge()
        Text(stringResource(R.string.update_hint), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Icon(painterResource(R.drawable.ic_expand_more), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Android holds apps back once the screen is off, and a download with them. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun AppUpdates(updater: Updater, version: String, update: UpdateState) {
    val context = LocalContext.current
    var mayNotify by remember { mutableStateOf(true) }
    // It can change in Android's own settings.
    LifecycleResumeEffect(updater) {
        mayNotify = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose {}
    }
    val openNotificationSettings = {
        context.startActivity(
            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName),
        )
    }
    // Android stops asking after two refusals, and then only its settings help.
    val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) mayNotify = true else openNotificationSettings()
    }
    if (!mayNotify) {
        SettingRow(
            stringResource(R.string.allow_notices), stringResource(R.string.allow_notices_body),
            Modifier.clickable {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                else openNotificationSettings()
            },
        )
    }
    val newer = update.available
    if (newer != null) {
        SettingRow(
            stringResource(R.string.update_available, newer),
            when (update.step) {
                UpdateStep.DOWNLOADING -> stringResource(R.string.update_downloading)
                UpdateStep.INSTALLING -> stringResource(R.string.update_installing)
                UpdateStep.INSTALL_FAILED -> stringResource(R.string.update_failed)
                else -> stringResource(R.string.update_installed, version)
            },
            before = { Badge() },
        ) { Button(updater::update, enabled = !update.updating) { Text(stringResource(R.string.update)) } }
    } else {
        SettingRow(
            stringResource(R.string.installed_version, version),
            when (update.step) {
                UpdateStep.CHECKING -> stringResource(R.string.update_checking)
                UpdateStep.CHECK_FAILED -> stringResource(R.string.update_check_failed)
                UpdateStep.CHECKED -> stringResource(R.string.update_none)
                else -> stringResource(R.string.update_check)
            },
            Modifier.clickable(onClick = updater::check),
        )
    }
}

/** With large text, the buttons go below the name. */
@Composable
private fun Subscriptions(onImport: () -> Unit, onExport: () -> Unit, canExport: Boolean) {
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 57.dp).padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.padding(end = 16.dp)) {
            Text(stringResource(R.string.subscriptions), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.subscriptions_body),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onImport) { Text(stringResource(R.string.import_confirm)) }
            OutlinedButton(onExport, enabled = canExport) { Text(stringResource(R.string.export)) }
        }
    }
}

@Composable
private fun DatabaseSize(settings: Settings, contents: StateFlow<Contents?>, onClick: () -> Unit) {
    val now by contents.collectAsStateWithLifecycle()
    val auto by settings.autoEpisodeLimit.flow.collectAsStateWithLifecycle()
    val limit by (if (auto) settings.foundEpisodeLimit else settings.episodeLimit).flow.collectAsStateWithLifecycle()
    val kept = if (limit == ALL_EPISODES) stringResource(R.string.keeps_all) else stringResource(R.string.keeps_newest, limit)
    SettingRow(
        stringResource(R.string.database_size),
        now?.let {
            stringResource(if (auto) R.string.database_size_auto else R.string.database_size_chosen, sizeLabel(it.bytes(limit)), sizeLabel(BACKUP_BYTES), kept)
        }.orEmpty(),
        Modifier.clickable(onClick = onClick),
    )
}

@Composable
fun AutoDownloadingScreen(
    settings: Settings, shows: List<Show>, onBack: () -> Unit, onQueue: (Boolean) -> Unit, onWifiOnly: (Boolean) -> Unit,
    onShow: (Long, Boolean) -> Unit,
) {
    val all by settings.autoDownloadAll.flow.collectAsStateWithLifecycle()
    val queue by settings.autoDownloadQueue.flow.collectAsStateWithLifecycle()
    val wifiOnly by settings.wifiOnly.flow.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.auto_downloading), onBack)
        LazyColumn(Modifier.fillMaxSize().testTag("auto-downloading")) {
            item {
                Section(R.string.global_settings)
                SwitchRow(
                    stringResource(R.string.auto_download_new), all, settings.autoDownloadAll::set,
                    stringResource(R.string.auto_download_new_body),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    stringResource(R.string.auto_download_queue), queue, onQueue, stringResource(R.string.auto_download_queue_body),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(stringResource(R.string.wifi_only), wifiOnly, onWifiOnly)
                if (shows.isNotEmpty()) Section(R.string.your_subscriptions)
            }
            items(shows, key = { it.id }) { show ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(show.title, all || show.autoDownload, { onShow(show.id, it) }, show.author, enabled = !all) {
                    Artwork(show.imageUrl, 40.dp, corner = 4.dp)
                }
            }
        }
    }
}

@Composable
fun SettingRow(
    title: String, detail: String, modifier: Modifier = Modifier, margin: Dp = 24.dp,
    before: @Composable () -> Unit = {}, weight: FontWeight? = null, below: @Composable () -> Unit = {}, after: @Composable () -> Unit = {},
) = SettingRow(title, AnnotatedString(detail), modifier, margin, before, weight, below, after)

@Composable
private fun SettingRow(
    title: String, detail: AnnotatedString, modifier: Modifier = Modifier, margin: Dp = 24.dp,
    before: @Composable () -> Unit = {}, weight: FontWeight? = null, below: @Composable () -> Unit = {}, after: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 57.dp).padding(horizontal = margin, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        before()
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = weight, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            below()
        }
        after()
    }
}

@Composable
fun SwitchRow(
    title: String, on: Boolean, onChange: (Boolean) -> Unit, detail: String = "", enabled: Boolean = true, margin: Dp = 24.dp,
    before: @Composable () -> Unit = {},
) = SettingRow(
    title, detail, Modifier.toggleable(on, enabled, Role.Switch, onValueChange = onChange), margin, before,
) { Switch(on, onCheckedChange = null, enabled = enabled) }

/** One of a few choices, picked from a list. */
@Composable
private fun <T> ChoiceRow(
    name: Int, setting: Setting<T>, choices: List<T>, detail: (@Composable (T) -> String)? = null, label: @Composable (T) -> String,
) {
    val title = stringResource(name)
    val chosen by setting.flow.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    SettingRow(title, label(chosen), Modifier.clickable { choosing = true })
    if (!choosing) return
    AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                choices.forEach { choice ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(choice == chosen, role = Role.RadioButton) {
                            setting.set(choice)
                            choosing = false
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        RadioButton(choice == chosen, onClick = null)
                        Column(Modifier.padding(vertical = if (detail == null) 0.dp else 8.dp)) {
                            Text(label(choice), style = MaterialTheme.typography.bodyLarge)
                            if (detail != null) {
                                Text(detail(choice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ choosing = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Opens the player's dial. Every turn of it counts at once, so there is nothing to confirm. */
@Composable
private fun SpeedRow(setting: Setting<Float>) {
    val title = stringResource(R.string.playback_speed)
    val speed by setting.flow.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    SettingRow(title, stringResource(R.string.speed, speed), Modifier.clickable { choosing = true })
    if (!choosing) return
    AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            // The dialog's own color is for reading, and the dial stands out as in the player.
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                SpeedPicker(speed, setting::set, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()))
            }
        },
        confirmButton = { TextButton({ choosing = false }) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun secondsLabel(seconds: Int) = stringResource(R.string.seconds, seconds)

@Composable
private fun themeLabel(theme: Theme) = stringResource(
    when (theme) {
        Theme.SYSTEM -> R.string.theme_system
        Theme.LIGHT -> R.string.theme_light
        Theme.DARK -> R.string.theme_dark
    },
)

@Composable
private fun layoutLabel(layout: Layout) = stringResource(
    when (layout) {
        Layout.COMFORTABLE -> R.string.layout_comfortable
        Layout.COMPACT -> R.string.layout_compact
    },
)

@Composable
private fun layoutBody(layout: Layout) = stringResource(
    when (layout) {
        Layout.COMFORTABLE -> R.string.layout_comfortable_body
        Layout.COMPACT -> R.string.layout_compact_body
    },
)

@Composable
private fun coversLabel(covers: Covers) = stringResource(
    when (covers) {
        Covers.SHOW -> R.string.covers_show
        Covers.EPISODE -> R.string.covers_episode
    },
)

@Composable
private fun coversBody(covers: Covers) = stringResource(
    when (covers) {
        Covers.SHOW -> R.string.covers_show_body
        Covers.EPISODE -> R.string.covers_episode_body
    },
)

@Composable
private fun daysLabel(days: Int) = when (days) {
    Settings.FOREVER -> stringResource(R.string.never)
    1 -> stringResource(R.string.after_24_hours)
    else -> pluralStringResource(R.plurals.after_days, days, days)
}

package io.github.pahwaranger.podcasts.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.Setting
import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.Theme
import io.github.pahwaranger.podcasts.data.Show

@Composable
fun SettingsScreen(
    settings: Settings, shows: List<Show>, onBack: () -> Unit, onAutoDownloading: () -> Unit, onImport: () -> Unit, onExport: () -> Unit,
) {
    val auto by settings.autoDownload.flow.collectAsStateWithLifecycle()
    val playNext by settings.playNext.flow.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.settings), onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Section(R.string.downloads)
            val on = shows.count { it.autoDownload }
            SettingRow(
                stringResource(R.string.auto_downloading),
                if (auto && on > 0) pluralStringResource(R.plurals.auto_downloading_on, shows.size, on, shows.size)
                else stringResource(R.string.off),
                Modifier.clickable(onClick = onAutoDownloading),
            )
            ChoiceRow(R.string.remove_completed, settings.keepCompletedDays, listOf(1, 7, Settings.FOREVER)) { daysLabel(it) }
            ChoiceRow(R.string.remove_unfinished, settings.keepUnfinishedDays, listOf(30, 90, Settings.FOREVER)) { daysLabel(it) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Section(R.string.playback)
            ChoiceRow(R.string.skip_back, settings.skipBackSeconds, listOf(5, 10, 30)) { secondsLabel(it) }
            ChoiceRow(R.string.skip_forward, settings.skipForwardSeconds, listOf(10, 30)) { secondsLabel(it) }
            SwitchRow(stringResource(R.string.play_next), playNext, settings.playNext::set, stringResource(R.string.play_next_body))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Section(R.string.your_subscriptions)
            SettingRow(stringResource(R.string.import_subscriptions), stringResource(R.string.import_body), Modifier.clickable(onClick = onImport))
            if (shows.isNotEmpty()) {
                SettingRow(stringResource(R.string.export_subscriptions), stringResource(R.string.export_body), Modifier.clickable(onClick = onExport))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Section(R.string.appearance)
            ChoiceRow(R.string.theme, settings.theme, Theme.entries) { themeLabel(it) }
        }
    }
}

@Composable
fun AutoDownloadingScreen(
    settings: Settings, shows: List<Show>, onBack: () -> Unit, onWifiOnly: (Boolean) -> Unit, onShow: (Long, Boolean) -> Unit,
) {
    val auto by settings.autoDownload.flow.collectAsStateWithLifecycle()
    val wifiOnly by settings.wifiOnly.flow.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.auto_downloading), onBack)
        LazyColumn(Modifier.fillMaxSize().testTag("auto-downloading")) {
            item {
                Section(R.string.global_settings)
                SwitchRow(stringResource(R.string.auto_download_new), auto, settings.autoDownload::set)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(stringResource(R.string.wifi_only), wifiOnly, onWifiOnly, enabled = auto)
                if (shows.isNotEmpty()) Section(R.string.your_subscriptions)
            }
            items(shows, key = { it.id }) { show ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(show.title, auto && show.autoDownload, { onShow(show.id, it) }, show.author, enabled = auto) {
                    Artwork(show.imageUrl, 40.dp, corner = 4.dp)
                }
            }
        }
    }
}

@Composable
private fun Section(title: Int) = Text(
    stringResource(title),
    Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun SettingRow(
    title: String, detail: String, modifier: Modifier = Modifier,
    before: @Composable () -> Unit = {}, after: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 57.dp).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        before()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        after()
    }
}

@Composable
private fun SwitchRow(
    title: String, on: Boolean, onChange: (Boolean) -> Unit, detail: String = "", enabled: Boolean = true,
    before: @Composable () -> Unit = {},
) = SettingRow(
    title, detail, Modifier.toggleable(on, enabled, Role.Switch, onValueChange = onChange), before,
) { Switch(on, onCheckedChange = null, enabled = enabled) }

/** One of a few choices, picked from a list. */
@Composable
private fun <T> ChoiceRow(name: Int, setting: Setting<T>, choices: List<T>, label: @Composable (T) -> String) {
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
                        Text(label(choice), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton({ choosing = false }) { Text(stringResource(R.string.cancel)) } },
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
private fun daysLabel(days: Int) = when (days) {
    Settings.FOREVER -> stringResource(R.string.never)
    1 -> stringResource(R.string.after_24_hours)
    else -> pluralStringResource(R.plurals.after_days, days, days)
}

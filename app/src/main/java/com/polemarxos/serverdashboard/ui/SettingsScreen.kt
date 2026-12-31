package com.polemarxos.serverdashboard.ui

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polemarxos.serverdashboard.R
import com.polemarxos.serverdashboard.data.DebugLog
import com.polemarxos.serverdashboard.data.ThemeMode

@Composable
fun SettingsScreen(ui: Ui, actions: Actions, onTab: (Tab) -> Unit = {}) {
    var log by remember { mutableStateOf<String?>(null) }
    val s = ui.settings
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title(stringResource(R.string.tab_settings))
        SectionCard(stringResource(R.string.servers)) {
            ui.servers.forEach { srv ->
                Row(Modifier.fillMaxWidth().clickable { actions.edit(srv.id) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(srv.name, style = MaterialTheme.typography.bodyLarge)
                        Note(srv.user + "@" + srv.host + if (srv.port == 22) "" else ":${srv.port}")
                    }
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Note(stringResource(R.string.servers_text))
            FilledTonalButton({ actions.edit(null) }) { Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.new_server)) }
        }
        SectionCard {
            Row(Modifier.fillMaxWidth().clickable { onTab(Tab.ALERTS) }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.tab_alerts), style = MaterialTheme.typography.titleMedium)
                    Note(stringResource(if (s.alerts) R.string.alerts_are_on else R.string.alerts_are_off))
                }
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SectionCard(stringResource(R.string.look)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ThemeMode.SYSTEM to R.string.system_theme, ThemeMode.LIGHT to R.string.light, ThemeMode.DARK to R.string.dark).forEach { (m, t) ->
                    FilterChip(s.theme == m, { actions.updateSettings { it.copy(theme = m) } }, { Text(stringResource(t)) })
                }
            }
            if (Build.VERSION.SDK_INT >= 31) SwitchRow(stringResource(R.string.dynamic), s.dynamicColor) { v -> actions.updateSettings { it.copy(dynamicColor = v) } }
            Text(stringResource(R.string.language), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("" to stringResource(R.string.system_theme), "el" to "Ελληνικά", "en" to "English").forEach { (tag, name) -> FilterChip(ui.language == tag, { actions.setLanguage(tag) }, { Text(name) }) }
            }
        }
        SectionCard(stringResource(R.string.about)) {
            Note(stringResource(R.string.about_text, ui.version))
            SwitchRow(stringResource(R.string.auto_update), s.autoUpdate) { v -> actions.updateSettings { it.copy(autoUpdate = v) } }
            FlowRow {
                TextButton(actions::checkUpdate) { Text(stringResource(R.string.check_updates)) }
                TextButton({ log = DebugLog.text() }) { Text(stringResource(R.string.log)) }
                TextButton(actions::openWebsite) { Text("polemarxos.github.io") }
            }
        }
    }
    log?.let { text ->
        AlertDialog(
            onDismissRequest = { log = null }, title = { Text(stringResource(R.string.log)) },
            text = { Text(text.ifBlank { stringResource(R.string.log_empty) }, Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton({ actions.copy(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.copy)) } },
            dismissButton = {
                TextButton({ actions.clearLog(); log = "" }) { Text(stringResource(R.string.clear)) }
                TextButton({ log = null }) { Text(stringResource(R.string.close)) }
            },
        )
    }
}

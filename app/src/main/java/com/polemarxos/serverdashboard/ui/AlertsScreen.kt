package com.polemarxos.serverdashboard.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polemarxos.serverdashboard.R
import com.polemarxos.serverdashboard.Words
import com.polemarxos.serverdashboard.core.Event
import com.polemarxos.serverdashboard.core.Kind

fun LazyListScope.alerts(ui: Ui, actions: Actions, now: Long, back: () -> Unit) {
    item { Row(verticalAlignment = Alignment.CenterVertically) { IconButton(back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }; Title(stringResource(R.string.tab_alerts)) } }
    item { SwitchCard(ui, actions) }
    val p = ui.phone
    if (ui.settings.alerts && !p.notifications) item {
        SectionCard(stringResource(R.string.need_notifications)) {
            Note(stringResource(R.string.need_notifications_text)); Button(actions::allowNotifications) { Text(stringResource(R.string.allow)) }
        }
    }
    if (ui.settings.alerts && !p.battery) item {
        SectionCard(stringResource(R.string.need_battery)) {
            Note(stringResource(R.string.need_battery_text)); Button(actions::allowBattery) { Text(stringResource(R.string.allow)) }
        }
    }
    if (ui.settings.alerts) item { CheckCard(ui, actions, now) }
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.history), Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (ui.events.isNotEmpty()) TextButton(actions::clearEvents) { Text(stringResource(R.string.clear)) }
        }
    }
    if (ui.events.isEmpty()) item { Note(stringResource(R.string.history_empty)) }
    items(ui.events) { EventRow(it, ui.servers.size > 1, now) }
}

@Composable
private fun SwitchCard(ui: Ui, actions: Actions) = SectionCard {
    SwitchRow(stringResource(R.string.alerts_switch), ui.settings.alerts, change = actions::setAlerts)
    Note(stringResource(if (ui.settings.alerts) R.string.alerts_on else R.string.alerts_off))
}

@Composable
private fun CheckCard(ui: Ui, actions: Actions, now: Long) {
    val every = ui.settings.every
    SectionCard(stringResource(R.string.background)) {
        Note(stringResource(R.string.background_text))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60).forEach { m -> FilterChip(every == m, { actions.setEvery(m) }, { Text(stringResource(R.string.dur_m, m)) }) }
        }
        val late = ui.checked > 0 && now - ui.checked > every * 4 * 60_000L
        Text(if (ui.checked == 0L) stringResource(R.string.checked_never) else stringResource(R.string.checked_at, dayTime(ui.checked, now)),
            style = MaterialTheme.typography.bodyMedium, color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        if (late) Note(stringResource(R.string.checked_late), color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(actions::checkNow, enabled = !ui.checking) { Text(stringResource(R.string.check_now)) }
            OutlinedButton(actions::testNotification, enabled = ui.phone.notifications) { Text(stringResource(R.string.test)) }
            if (ui.checking) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
        if (ui.phone.xiaomi) {
            Note(stringResource(R.string.xiaomi_text))
            TextButton(actions::openAutostart, shape = androidx.compose.ui.graphics.RectangleShape, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.xiaomi_open)) }
        }
    }
}

@Composable
private fun EventRow(e: Event, names: Boolean, now: Long) {
    val c = LocalContext.current
    val (icon, color) = when {
        !e.problem -> Icons.Outlined.CheckCircle to good
        e.kind == Kind.REBOOT || e.kind == Kind.RESTARTED -> Icons.Outlined.RestartAlt to MaterialTheme.colorScheme.tertiary
        else -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.error
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(22.dp), tint = color)
        Column(Modifier.weight(1f)) {
            Text(Words.title(c, e), style = MaterialTheme.typography.bodyLarge)
            Words.detail(c, e)?.let { Note(it) }
            Text(dayTime(e.at, now) + if (names) " · " + e.name else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

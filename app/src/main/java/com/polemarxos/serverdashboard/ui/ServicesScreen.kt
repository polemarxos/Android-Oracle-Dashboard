package com.polemarxos.serverdashboard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.polemarxos.serverdashboard.R
import com.polemarxos.serverdashboard.core.*

enum class Filter(val label: Int) { ALL(R.string.fl_all), WATCHED(R.string.fl_watched), RUNNING(R.string.fl_running), FAILED(R.string.fl_failed) }

fun LazyListScope.services(ui: Ui, server: Server, actions: Actions, query: String, onQuery: (String) -> Unit, filter: Filter, onFilter: (Filter) -> Unit) {
    val live = ui.now
    val all = live.units
    item { Title(stringResource(R.string.tab_services)) }
    if (live.fail != null) { item { SectionCard { Note(stringResource(R.string.services_offline)); Button(actions::retry) { Text(stringResource(R.string.try_again)) } } }; return }
    if (all == null) { item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { CircularProgressIndicator() } }; return }
    // A watched service that the server no longer lists must still be there to be taken off.
    val gone = server.watched.filter { u -> all.none { it.name == u } }.map { Unit_(it, "not-found", "inactive", "", "") }
    val shown = (gone + all).filter {
        (query.isBlank() || query.trim().let { q -> it.name.contains(q, true) || it.text.contains(q, true) }) &&
            when (filter) { Filter.ALL -> true; Filter.WATCHED -> it.name in server.watched; Filter.RUNNING -> it.sub == "running"; Filter.FAILED -> it.failed }
    }.sortedWith(compareBy({ !it.failed }, { it.name !in server.watched }, { it.name.lowercase() }))
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(query, onQuery, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.search)) }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true,
                trailingIcon = if (query.isEmpty()) null else ({ IconButton({ onQuery("") }) { Icon(Icons.Outlined.Close, stringResource(R.string.clear)) } }), shape = RoundedCornerShape(14.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Filter.entries.forEach { f -> FilterChip(filter == f, { onFilter(f) }, { Text(stringResource(f.label)) }) }
            }
            Note(stringResource(R.string.bell_hint))
        }
    }
    if (shown.isEmpty()) item { Note(stringResource(R.string.none_found), Modifier.padding(vertical = 16.dp)) }
    items(shown, key = { it.name }) { u -> UnitRow(u, u.name in server.watched, u.name in live.busy, actions) }
}

@Composable
private fun UnitRow(u: Unit_, watched: Boolean, busy: Boolean, actions: Actions) {
    var open by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf<Services.Verb?>(null) }
    val stopped = watched && !u.running
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column {
            Row(Modifier.clickable(onClickLabel = stringResource(R.string.details)) { open = !open }.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Dot(if (u.failed || stopped) MaterialTheme.colorScheme.error else if (u.running) good else MaterialTheme.colorScheme.outline)
                Column(Modifier.weight(1f)) {
                    Text(u.short, style = MaterialTheme.typography.bodyLarge)
                    Text(stateWord(u.active) + if (u.text.isEmpty()) "" else " · " + u.text, style = MaterialTheme.typography.bodySmall, maxLines = if (open) 6 else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        color = if (u.failed || stopped) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                IconToggleButton(watched, { actions.watchService(u.name, it) }, enabled = Services.valid(u.name)) {
                    Icon(if (watched) Icons.Filled.Notifications else Icons.Outlined.NotificationsNone, stringResource(if (watched) R.string.unwatch else R.string.watch, u.short),
                        tint = if (watched) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (open) FlowRow(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val ok = !busy && Services.valid(u.name)
                if (u.running) {
                    FilledTonalButton({ sure = Services.Verb.RESTART }, enabled = ok) { Text(stringResource(R.string.restart)) }
                    OutlinedButton({ sure = Services.Verb.STOP }, enabled = ok) { Text(stringResource(R.string.stop)) }
                } else FilledTonalButton({ actions.act(Services.Verb.START, u.name) }, enabled = ok) { Text(stringResource(R.string.start)) }
                OutlinedButton({ actions.openLogs(u.name) }, enabled = Services.valid(u.name)) { Text(stringResource(R.string.logs)) }
            }
        }
    }
    sure?.let { v ->
        AlertDialog(
            onDismissRequest = { sure = null },
            title = { Text(stringResource(if (v == Services.Verb.STOP) R.string.sure_stop else R.string.sure_restart, u.short)) },
            text = if (Services.carriesUs(u.name)) ({ Text(stringResource(R.string.sure_ssh)) }) else null,
            confirmButton = { TextButton({ sure = null; actions.act(v, u.name) }) { Text(stringResource(if (v == Services.Verb.STOP) R.string.stop else R.string.restart)) } },
            dismissButton = { TextButton({ sure = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(log: LogUi, actions: Actions, snackbar: SnackbarHostState) {
    BackHandler { actions.closeLogs() }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                { Text(log.unit.removeSuffix(".service"), maxLines = 1) },
                navigationIcon = { IconButton(actions::closeLogs) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton({ actions.openLogs(log.unit) }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.refresh)) }
                    IconButton({ log.text?.let(actions::copy) }, enabled = !log.text.isNullOrBlank()) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy)) }
                },
            )
        },
    ) { pad ->
        val lines = remember(log.text) { log.text.orEmpty().trimEnd().lines() }
        val list = rememberLazyListState()
        LaunchedEffect(log.text) { if (lines.size > 1) list.scrollToItem(lines.size - 1) }
        Box(Modifier.fillMaxSize().padding(pad)) {
            when {
                log.fail -> Note(stringResource(R.string.logs_failed), Modifier.padding(16.dp))
                log.text == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                log.text.isBlank() -> Note(stringResource(R.string.logs_empty), Modifier.padding(16.dp))
                else -> LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(16.dp, 8.dp)) {
                    items(lines) { Text(it, Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)) }
                }
            }
        }
    }
}

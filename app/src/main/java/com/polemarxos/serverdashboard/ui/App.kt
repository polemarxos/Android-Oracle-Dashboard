package com.polemarxos.serverdashboard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.polemarxos.serverdashboard.Live
import com.polemarxos.serverdashboard.Terminal
import com.polemarxos.serverdashboard.R
import com.polemarxos.serverdashboard.core.Event
import com.polemarxos.serverdashboard.core.Server
import com.polemarxos.serverdashboard.data.Settings

data class Ui(
    val tab: Tab = Tab.STATUS,
    val servers: List<Server> = emptyList(), val selected: String = "", val live: Map<String, Live> = emptyMap(),
    val events: List<Event> = emptyList(), val settings: Settings = Settings(), val checked: Long = 0, val checking: Boolean = false,
    val phone: Phone = Phone(), val language: String = "", val version: String = "",
    /** Server being edited; id "" = a new one. */
    val editing: Form? = null, val form: FormUi = FormUi(),
    val log: LogUi? = null,
    /** Answer of the server to a command that did not work: service and text. */
    val message: Pair<String, String>? = null,
    val terminal: Terminal.Now = Terminal.Now(), val addons: AddonsUi = AddonsUi(),
) {
    val server get() = servers.find { it.id == selected }
    val now get() = live[selected] ?: Live()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppScreen(ui: Ui, onTab: (Tab) -> Unit, actions: Actions, snackbar: SnackbarHostState = remember { SnackbarHostState() }, now: Long = System.currentTimeMillis(), views: Views = Views()) {
    val form = ui.editing ?: if (ui.servers.isEmpty()) Form() else null
    if (form != null) { FormScreen(form, ui, actions, snackbar); return }
    if (ui.log != null) { LogScreen(ui.log, actions, snackbar); return }
    val server = ui.server ?: return
    ui.addons.open?.let { (a, p) -> AddonScreen(a, p, server, ui.now.connected, actions, views); return }
    BackHandler(ui.tab != Tab.STATUS) { onTab(Tab.STATUS) }
    var query by rememberSaveable(server.id) { mutableStateOf("") }
    var filter by rememberSaveable(server.id) { mutableStateOf(Filter.ALL) }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            // While typing in the terminal every line counts.
            if (ui.tab != Tab.TERMINAL || !WindowInsets.isImeVisible) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                (Tab.entries - Tab.ALERTS).forEach { t ->
                    val (icon, label) = when (t) {
                        Tab.STATUS -> Icons.Outlined.MonitorHeart to R.string.tab_status
                        Tab.SERVICES -> Icons.Outlined.Dns to R.string.tab_services
                        Tab.TERMINAL -> Icons.Outlined.Terminal to R.string.tab_terminal
                        Tab.ADDONS -> Icons.Outlined.Extension to R.string.tab_addons
                        else -> Icons.Outlined.Settings to R.string.tab_settings
                    }
                    val hint = stringResource(R.string.addon_news)
                    val warn = t == Tab.ADDONS && ui.addons.newer.isNotEmpty()
                    NavigationBarItem(ui.tab == t || (t == Tab.STATUS && ui.tab == Tab.ALERTS), { onTab(t) }, icon = { BadgedBox({ if (warn) Badge(Modifier.semantics { contentDescription = hint }) }) { Icon(icon, null) } }, label = {
                        // Greek labels are long: shrink instead of cutting them.
                        BasicText(stringResource(label), Modifier.padding(horizontal = 2.dp), maxLines = 1, style = MaterialTheme.typography.labelMedium.copy(color = LocalContentColor.current),
                            autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 11.5.sp, stepSize = 0.5.sp))
                    })
                }
            }
        },
    ) { pad ->
        if (ui.tab == Tab.TERMINAL) TerminalScreen(ui, server, actions, views, Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding())
        else LazyColumn(Modifier.fillMaxSize().padding(pad).imePadding(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (ui.tab) {
                Tab.STATUS -> status(ui, server, actions, now, onTab)
                Tab.SERVICES -> services(ui, server, actions, query, { query = it }, filter, { filter = it })
                Tab.ALERTS -> alerts(ui, actions, now) { onTab(Tab.STATUS) }
                Tab.ADDONS -> addons(ui, actions)
                Tab.SETTINGS -> item { SettingsScreen(ui, actions, onTab) }
                Tab.TERMINAL -> {}
            }
        }
        ui.message?.let { (unit, text) ->
            AlertDialog(
                onDismissRequest = actions::closeMessage, title = { Text(stringResource(R.string.act_failed, unit.removeSuffix(".service"))) },
                text = { Text(if ("password is required" in text || "a terminal is required" in text) stringResource(R.string.act_sudo) else text) },
                confirmButton = { TextButton(actions::closeMessage) { Text(stringResource(R.string.close)) } },
            )
        }
        UpdateDialog()
    }
}

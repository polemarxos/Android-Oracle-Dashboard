package com.polemarxos.serverdashboard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.polemarxos.serverdashboard.R
import com.polemarxos.serverdashboard.addon.Addon
import com.polemarxos.serverdashboard.addon.Newer

fun LazyListScope.addons(ui: Ui, actions: Actions) {
    val u = ui.addons
    item { Title(stringResource(R.string.tab_addons)) }
    if (u.all.isEmpty()) item { SectionCard { Note(stringResource(R.string.addons_none)) } }
    items(u.all, key = { it.id }) { AddonCard(it, u.newer[it.id], u.busy, actions) }
    item {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Button(actions::pickAddon, enabled = !u.busy) { Text(stringResource(R.string.install_file)) }
            if (u.all.any { it.source != null }) OutlinedButton(actions::checkAddons, enabled = !u.busy) { Text(stringResource(R.string.check_updates)) }
            if (u.busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
    }
    if (u.all.any { it.source != null }) item { KeyCard(u.hasKey, actions) }
    item { Dialogs(u, actions) }
}

@Composable
private fun AddonCard(a: Addon, newer: Newer?, busy: Boolean, actions: Actions) {
    var remove by remember { mutableStateOf(false) }
    SectionCard(a.name) {
        if (a.text.isNotBlank()) Note(a.text)
        Column {
            a.pages.forEachIndexed { i, p ->
                if (i > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable { actions.openAddon(a.id, i) }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(p.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (newer != null) FilledTonalButton({ actions.updateAddon(a) }, enabled = !busy) { Text(stringResource(R.string.addon_update, newer.version)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Note(stringResource(R.string.version, a.version), Modifier.weight(1f))
            TextButton({ remove = true }, enabled = !busy) { Text(stringResource(R.string.remove)) }
        }
    }
    if (remove) AlertDialog(
        onDismissRequest = { remove = false }, title = { Text(stringResource(R.string.remove_sure, a.name)) }, text = { Text(stringResource(R.string.addon_remove_text)) },
        confirmButton = { TextButton({ remove = false; actions.removeAddon(a.id) }) { Text(stringResource(R.string.remove)) } },
        dismissButton = { TextButton({ remove = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun KeyCard(has: Boolean, actions: Actions) {
    var edit by remember { mutableStateOf(false) }
    SectionCard(stringResource(R.string.github_key)) {
        Note(stringResource(if (has) R.string.github_key_saved else R.string.github_key_text))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ edit = true }) { Text(stringResource(if (has) R.string.change else R.string.add_key)) }
            if (has) TextButton({ actions.setGithubKey("") }) { Text(stringResource(R.string.remove)) }
        }
    }
    if (edit) {
        var key by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { edit = false }, title = { Text(stringResource(R.string.github_key)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.github_key_how))
                    OutlinedTextField(key, { key = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.github_key)) })
                }
            },
            confirmButton = { TextButton({ edit = false; actions.setGithubKey(key) }, enabled = key.isNotBlank()) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ edit = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Dialogs(u: AddonsUi, actions: Actions) {
    if (u.pending != null) AlertDialog(
        onDismissRequest = actions::refuseAddon, title = { Text(stringResource(R.string.install_sure, u.pending.name, u.pending.version)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (u.pending.author.isNotBlank()) Text(stringResource(R.string.addon_by, u.pending.author))
                Text(stringResource(R.string.install_text))
            }
        },
        confirmButton = { TextButton(actions::acceptAddon) { Text(stringResource(R.string.install)) } },
        dismissButton = { TextButton(actions::refuseAddon) { Text(stringResource(R.string.cancel)) } },
    )
    if (u.error != null) AlertDialog(
        onDismissRequest = actions::closeAddonError, text = { Text(stringResource(u.error)) },
        confirmButton = { TextButton(actions::closeAddonError) { Text(stringResource(R.string.close)) } },
    )
}

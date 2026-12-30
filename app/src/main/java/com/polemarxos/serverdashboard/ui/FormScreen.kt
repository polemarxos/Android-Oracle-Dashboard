package com.polemarxos.serverdashboard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.polemarxos.serverdashboard.R
import com.polemarxos.serverdashboard.Words
import com.polemarxos.serverdashboard.core.Fail
import com.polemarxos.serverdashboard.core.Fmt
import kotlin.math.roundToInt

// The password is left out on purpose: saved screen states can end up on the disk.
private val saver: Saver<Form, Any> = listSaver(
    { listOf(it.id, it.name, it.host, it.port, it.user, it.withKey, it.cpu, it.ram, it.disk, it.offline, it.failed) },
    { Form(it[0] as String, it[1] as String, it[2] as String, it[3] as String, it[4] as String, it[5] as Boolean, "", it[6] as Int, it[7] as Int, it[8] as Int, it[9] as Boolean, it[10] as Boolean) },
)

@Composable
fun FormScreen(start: Form, ui: Ui, actions: Actions, snackbar: SnackbarHostState) {
    var f by rememberSaveable(start.id, stateSaver = saver) { mutableStateOf(start) }
    var remove by remember { mutableStateOf(false) }
    val u = ui.form
    val new = start.id.isEmpty()
    val first = ui.servers.isEmpty()
    BackHandler(!first) { actions.closeForm() }
    val address = Fmt.address(f.host)
    val port = address?.third ?: f.port.toIntOrNull()?.takeIf { it in 1..65535 }
    val ready = address != null && port != null && (address.first ?: f.user).isNotBlank() && !u.busy &&
        (if (f.withKey) u.keyName.isNotEmpty() else f.password.isNotEmpty() || (!new && start.withKey == f.withKey))
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (first) Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Image(painterResource(R.drawable.logo), null, Modifier.size(56.dp))
                Text(stringResource(R.string.welcome), style = MaterialTheme.typography.titleLarge)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(actions::closeForm) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
                Title(if (new) stringResource(R.string.new_server) else start.name)
            }
            SectionCard(stringResource(R.string.connection)) {
                Field(f.name, R.string.name, { f = f.copy(name = it) }, placeholder = "Oracle", caps = true)
                Field(f.host, R.string.host, { f = f.copy(host = it) }, KeyboardType.Uri, "203.0.113.10", error = f.host.isNotBlank() && address == null)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(0.62f)) { Field(f.user, R.string.user, { f = f.copy(user = it) }, KeyboardType.Email) }
                    Box(Modifier.weight(0.38f)) { Field(f.port, R.string.port, { f = f.copy(port = it.filter(Char::isDigit).take(5)) }, KeyboardType.Number, error = port == null) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(f.withKey, { f = f.copy(withKey = true) }, { Text(stringResource(R.string.with_key)) })
                    FilterChip(!f.withKey, { f = f.copy(withKey = false) }, { Text(stringResource(R.string.with_password)) })
                }
                if (f.withKey) {
                    Note(stringResource(R.string.key_text))
                    OutlinedButton(actions::pickKey) { Text(u.keyName.ifEmpty { stringResource(R.string.pick_key) }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                    if (u.keyError != null) Text(stringResource(u.keyError), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    if (u.wantsPassphrase) Password(f.password, R.string.passphrase, null) { f = f.copy(password = it) }
                } else Password(f.password, R.string.password, if (!new && !start.withKey) R.string.password_kept else null) { f = f.copy(password = it) }
            }
            if (!new) SectionCard(stringResource(R.string.when_alert)) {
                SwitchRow(stringResource(R.string.al_offline), f.offline) { f = f.copy(offline = it) }
                SwitchRow(stringResource(R.string.al_failed), f.failed) { f = f.copy(failed = it) }
                Limit(R.string.al_cpu, f.cpu) { f = f.copy(cpu = it) }
                Limit(R.string.al_ram, f.ram) { f = f.copy(ram = it) }
                Limit(R.string.al_disk, f.disk) { f = f.copy(disk = it) }
            }
            if (u.fail != null) Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val (t, x) = Words.fail(u.fail)
                    Text(stringResource(t), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(x, port ?: 22), style = MaterialTheme.typography.bodyMedium)
                    if (u.fail == Fail.HOST_KEY) TextButton({ actions.forgetHostKey(f) }) { Text(stringResource(R.string.see_new_key)) }
                }
            }
            Button({ actions.submit(f) }, Modifier.fillMaxWidth(), enabled = ready) {
                if (u.busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalContentColor.current); Spacer(Modifier.width(10.dp)) }
                Text(stringResource(if (u.busy) R.string.connecting else if (new) R.string.connect else R.string.save))
            }
            if (!new) TextButton({ remove = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.remove_server), color = MaterialTheme.colorScheme.error) }
        }
    }
    u.newHostKey?.let { k ->
        AlertDialog(
            onDismissRequest = actions::dismissHostKey, title = { Text(stringResource(R.string.trust_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.trust_text))
                    val type = k.substringBefore(' ')
                    SelectionContainer { Text("$type\nSHA256:${k.substringAfter(' ')}", style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)) }
                    Text(stringResource(R.string.trust_check))
                    val file = when { type.startsWith("ecdsa") -> "ecdsa"; type == "ssh-rsa" -> "rsa"; else -> "ed25519" }
                    SelectionContainer { Text("ssh-keygen -lf /etc/ssh/ssh_host_${file}_key.pub", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)) }
                }
            },
            confirmButton = { TextButton({ actions.acceptHostKey(f) }) { Text(stringResource(R.string.trust)) } },
            dismissButton = { TextButton(actions::dismissHostKey) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (remove) AlertDialog(
        onDismissRequest = { remove = false }, title = { Text(stringResource(R.string.remove_sure, start.name)) }, text = { Text(stringResource(R.string.remove_text)) },
        confirmButton = { TextButton({ remove = false; actions.remove(start.id) }) { Text(stringResource(R.string.remove)) } },
        dismissButton = { TextButton({ remove = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Field(value: String, label: Int, change: (String) -> Unit, type: KeyboardType = KeyboardType.Text, placeholder: String = "", caps: Boolean = false, error: Boolean = false) =
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) }, placeholder = { Text(placeholder) }, singleLine = true, isError = error,
        keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = caps, capitalization = if (caps) KeyboardCapitalization.Sentences else KeyboardCapitalization.None))

@Composable
private fun Password(value: String, label: Int, note: Int?, change: (String) -> Unit) =
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        supportingText = if (note == null) null else ({ Text(stringResource(note)) }), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))

@Composable
private fun Limit(label: Int, value: Int, change: (Int) -> Unit) = Column {
    Text(stringResource(label, value))
    Slider(value.toFloat(), { change((it / 5).roundToInt() * 5) }, valueRange = 50f..100f, steps = 9)
}

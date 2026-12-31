package com.polemarxos.serverdashboard.ui

import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.polemarxos.serverdashboard.R
import com.polemarxos.serverdashboard.Terminal
import com.polemarxos.serverdashboard.Words
import com.polemarxos.serverdashboard.addon.Addon
import com.polemarxos.serverdashboard.addon.Addons
import com.polemarxos.serverdashboard.core.Server
import com.polemarxos.serverdashboard.web.AddonHost
import com.polemarxos.serverdashboard.web.Files
import com.polemarxos.serverdashboard.web.Web
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64

/** What the screens need from the activity to show web pages; the tests put pictures in their place. */
class Views(
    val files: Files? = null,
    val terminal: (@Composable (Modifier) -> Unit)? = null,
    val addon: (@Composable (Modifier) -> Unit)? = null,
)

private const val TERM = "https://terminal.addon.example"

/** The WebView with xterm.js and the lines to it. */
private class Screen(val web: Web, val mods: MutableState<Pair<Boolean, Boolean>>) {
    var cols = 0; var rows = 0
    fun js(code: String) = web.evaluateJavascript(code, null)
    fun key(k: String) = js("T.key(${JSONObject.quote(k)})")

    private val main = Handler(Looper.getMainLooper())
    private val waiting = ByteArrayOutputStream()
    private var posted = false

    /** Comes from another thread in small pieces; goes to the page at most once per picture. */
    val sink: (ByteArray) -> Unit = { b ->
        synchronized(waiting) {
            waiting.write(b)
            if (!posted) { posted = true; main.postDelayed({ val all = synchronized(waiting) { posted = false; waiting.toByteArray().also { waiting.reset() } }; js("T.write('" + Base64.getEncoder().encodeToString(all) + "')") }, 16) }
        }
    }
}

@Composable
fun TerminalScreen(ui: Ui, server: Server, actions: Actions, views: Views, modifier: Modifier) {
    val context = LocalContext.current
    val mods = remember { mutableStateOf(false to false) }
    var screen by remember { mutableStateOf<Screen?>(null) }
    val now = ui.terminal
    val open = now.state == Terminal.State.OPEN
    Column(modifier.background(Color(0xFF0D1524))) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(server.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton({
                val t = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                if (t.isNotEmpty()) screen?.js("T.paste('" + Base64.getEncoder().encodeToString(t.toByteArray()) + "')")
            }, enabled = open) { Icon(Icons.Outlined.ContentPaste, stringResource(R.string.paste)) }
            IconButton({ screen?.web?.evaluateJavascript("T.all()") { r -> runCatching { actions.copy(String(Base64.getDecoder().decode(r.trim('"')))) } } }) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy_all)) }
            IconButton({ actions.updateSettings { it.copy(font = maxOf(8, it.font - 1)) } }) { Icon(Icons.Outlined.TextDecrease, stringResource(R.string.smaller)) }
            IconButton({ actions.updateSettings { it.copy(font = minOf(28, it.font + 1)) } }) { Icon(Icons.Outlined.TextIncrease, stringResource(R.string.larger)) }
            IconButton(actions::endShell, enabled = open) { Icon(Icons.Outlined.Close, stringResource(R.string.end_shell)) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (views.terminal != null) views.terminal.invoke(Modifier.fillMaxSize())
            else if (!Web.possible) Note(stringResource(R.string.old_webview), Modifier.padding(20.dp), Color(0xFFE3E9F3))
            else TerminalView(ui, server, actions, mods) { screen = it }
            if (now.state == Terminal.State.CONNECTING) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (now.state == Terminal.State.ENDED) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (now.fail == null) R.string.shell_ended else Words.fail(now.fail).first), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Button({ screen?.let { s -> s.js("T.reset()"); actions.startShell(s.cols, s.rows) } }) { Text(stringResource(R.string.new_shell)) }
        } else KeyRow(mods.value, open) { k -> screen?.let { s -> if (k == "ctrl" || k == "alt") s.js("T.mod('$k')") else s.key(k) } }
    }
}

@Composable
private fun TerminalView(ui: Ui, server: Server, actions: Actions, mods: MutableState<Pair<Boolean, Boolean>>, ready: (Screen?) -> Unit) {
    val context = LocalContext.current
    var round by remember { mutableIntStateOf(0) }
    val latest by rememberUpdatedState(actions)
    val font by rememberUpdatedState(ui.settings.font)
    key(server.id, round) {
        val s = remember {
            val assets = context.applicationContext.assets
            val web = Web(context, TERM, true) { p -> runCatching { assets.open("term/$p").use { it.readBytes() } }.getOrNull() }
            web.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            web.setBackgroundColor(0xFF0D1524.toInt())
            Screen(web, mods).also { s ->
                web.gone = { round++ }
                web.listen("host") { text, _ ->
                    val m = JSONObject(text)
                    when (m.getString("op")) {
                        "in" -> Terminal.type(Base64.getDecoder().decode(m.getString("d")))
                        "mods" -> mods.value = m.getBoolean("ctrl") to m.getBoolean("alt")
                        "size" -> { s.cols = m.getInt("cols"); s.rows = m.getInt("rows"); Terminal.resize(s.cols, s.rows) }
                        "ready" -> {
                            ready(s)
                            val now = Terminal.now.value
                            if (now.server != server.id || now.state == Terminal.State.NONE) latest.startShell(s.cols, s.rows)
                            Terminal.attach(s.sink).let { if (it.isNotEmpty()) s.js("T.replay('" + Base64.getEncoder().encodeToString(it) + "')") }
                            s.js("T.font(${font})")
                        }
                    }
                }
                web.loadUrl("$TERM/index.html")
            }
        }
        LaunchedEffect(ui.settings.font) { s.js("window.T && T.font(${ui.settings.font})") }
        DisposableEffect(s) { onDispose { Terminal.detach(s.sink); ready(null); mods.value = false to false; s.web.destroy() } }
        AndroidView({ s.web }, Modifier.fillMaxSize())
    }
}

@Composable
private fun KeyRow(mods: Pair<Boolean, Boolean>, on: Boolean, press: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest).horizontalScroll(rememberScrollState()).padding(6.dp, 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        listOf("esc" to "Esc", "tab" to "Tab", "ctrl" to "Ctrl", "alt" to "Alt", "up" to "↑", "down" to "↓", "left" to "←", "right" to "→", "\u0003" to "^C", "-" to "-", "/" to "/", "|" to "|", "~" to "~", "home" to "Home", "end" to "End", "pgup" to "PgUp", "pgdn" to "PgDn").forEach { (k, label) ->
            val active = k == "ctrl" && mods.first || k == "alt" && mods.second
            val says = when (k) { "up" -> stringResource(R.string.key_up); "down" -> stringResource(R.string.key_down); "left" -> stringResource(R.string.key_left); "right" -> stringResource(R.string.key_right); else -> null }
            Surface({ press(k) }, Modifier.heightIn(min = 42.dp).widthIn(min = 42.dp), enabled = on, shape = RoundedCornerShape(8.dp), color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest) {
                Box(Modifier.padding(horizontal = 10.dp), Alignment.Center) { Text(label, if (says == null) Modifier else Modifier.semanticsLabel(says), style = MaterialTheme.typography.labelLarge, maxLines = 1) }
            }
        }
    }
}

private fun Modifier.semanticsLabel(text: String) = clearAndSetSemantics { contentDescription = text }

@Composable
fun AddonScreen(a: Addon, page: Int, server: Server, connected: Boolean, actions: Actions, views: Views) {
    val p = a.pages[page]
    BackHandler { actions.closeAddon() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLowest).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(actions::closeAddon) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
            Text(p.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Dot(if (connected) good else MaterialTheme.colorScheme.error)
            Text(server.name, Modifier.padding(start = 8.dp, end = 16.dp).widthIn(max = 120.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (views.addon != null) views.addon.invoke(Modifier.weight(1f).fillMaxWidth())
        else AddonView(a, page, server, connected, views, Modifier.weight(1f).fillMaxWidth())
    }
}

@Composable
private fun AddonView(a: Addon, page: Int, server: Server, connected: Boolean, views: Views, modifier: Modifier) {
    val context = LocalContext.current
    var round by remember { mutableIntStateOf(0) }
    val online by rememberUpdatedState(connected)
    key(a, page, server.id, round) {
        val pair = remember {
            val p = a.pages[page]
            val origin = AddonHost.origin(a, p)
            val host = AddonHost(context, server, a, views.files!!)
            val folder = p.file.substringBeforeLast('/', "")
            val web = Web(context, origin, false) { path -> Addons.file(a.id, if (folder.isEmpty()) path else "$folder/$path")?.readBytes() }
            web.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            web.gone = { round++ }
            web.listen("dashHost") { t, reply -> host.handle(t, reply) }
            val prepare = { web.before(AddonHost.scripts(context, a, p, host.start(online))) }
            host.saved = { runCatching { prepare() } }
            prepare()
            web.loadUrl("$origin/${p.file.substringAfterLast('/')}")
            host to web
        }
        LaunchedEffect(connected) { pair.first.tell(connected); pair.first.saved() }
        DisposableEffect(pair) { onDispose { pair.first.saved = {}; pair.first.close(); pair.second.destroy() } }
        AndroidView({ pair.second }, modifier)
    }
}

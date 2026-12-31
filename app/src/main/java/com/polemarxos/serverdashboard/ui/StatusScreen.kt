package com.polemarxos.serverdashboard.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.serverdashboard.Live
import com.polemarxos.serverdashboard.Point
import com.polemarxos.serverdashboard.R
import com.polemarxos.serverdashboard.Words
import com.polemarxos.serverdashboard.core.*

fun LazyListScope.status(ui: Ui, server: Server, actions: Actions, now: Long, onTab: (Tab) -> Unit) {
    val live = ui.now
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { ServerPicker(ui, server, actions) }
            val on = ui.settings.alerts
            val warn = on && !(ui.phone.notifications && ui.phone.battery)
            IconButton({ onTab(Tab.ALERTS) }) {
                BadgedBox({ if (warn) Badge() }) { Icon(if (on) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff, stringResource(if (warn) R.string.alerts_off_badge else R.string.tab_alerts)) }
            }
        }
    }
    item { Hero(live, now) }
    if (live.fail != null) item { FailCard(live.fail, server, actions) }
    val snap = live.snap
    if (snap != null && live.fail == null) {
        item { LoadCard(server, snap, live) }
        item { NetCard(live) }
    }
    if (live.fail == null) item { WatchedCard(server, snap, onTab) }
    if (snap != null && live.fail == null) item { SystemCard(snap) }
}

@Composable
fun ServerPicker(ui: Ui, server: Server, actions: Actions) {
    var menu by remember { mutableStateOf(false) }
    val many = ui.servers.size > 1
    Box {
        Row(Modifier.clip(RoundedCornerShape(8.dp)).then(if (many) Modifier.clickable(onClickLabel = stringResource(R.string.pick_server)) { menu = true } else Modifier).padding(top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(server.name, Modifier.weight(1f, false).semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (many) Icon(Icons.Outlined.ArrowDropDown, null)
        }
        DropdownMenu(menu, { menu = false }) {
            ui.servers.forEach { s ->
                val bad = ui.live[s.id]?.active.orEmpty().isNotEmpty()
                DropdownMenuItem({ Text(s.name) }, { menu = false; actions.select(s.id) }, leadingIcon = { Dot(if (bad) MaterialTheme.colorScheme.error else good) })
            }
        }
    }
}

/** The first look: is something wrong? The line is the processor over the last minutes, drawn like the one of the icon. */
@Composable
private fun Hero(live: Live, now: Long) {
    val c = LocalContext.current
    val problems = live.active
    val off = live.fail != null
    val bad = problems.isNotEmpty() || (off && live.fail != Fail.PHONE_OFFLINE)
    val color = if (bad) Alarm else if (off) Color(0xFFA9B6CC) else Pulse
    Column(Modifier.fillMaxWidth().background(Navy, RoundedCornerShape(20.dp)).padding(20.dp, 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            when {
                live.fail == Fail.PHONE_OFFLINE -> stringResource(R.string.f_phone)
                problems.isNotEmpty() -> pluralStringResource(R.plurals.problems, problems.size, problems.size)
                off -> stringResource(Words.fail(live.fail!!).first)
                !live.connected -> stringResource(R.string.connecting)
                else -> stringResource(R.string.all_well)
            }, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
        )
        problems.forEach { e ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top = 6.dp)) { Dot(Alarm, 8.dp) }
                Column {
                    Text(Words.title(c, e), color = Color(0xFFF3F6FB), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.since, dayTime(e.at, now)), color = Color(0xFFB9C6DC), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Trace(if (off) emptyList() else live.trace, color)
        val snap = live.snap
        if (live.connected && snap != null) Text(stringResource(R.string.up_for, Words.uptime(c, snap.uptime)), color = Color(0xFFB9C6DC), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Trace(points: List<Point>, color: Color) {
    Canvas(Modifier.fillMaxWidth().height(56.dp).padding(vertical = 6.dp)) {
        val base = size.height - 2.dp.toPx()
        val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (points.size < 2) { drawLine(color.copy(alpha = 0.55f), Offset(0f, base), Offset(size.width, base), 3.dp.toPx(), StrokeCap.Round); return@Canvas }
        val step = size.width / 59
        val path = Path()
        points.forEachIndexed { i, p ->
            val x = size.width - (points.size - 1 - i) * step
            val y = base - p.cpu / 100f * (base - 2.dp.toPx())
            if (i == 0) { path.moveTo(0f, y); path.lineTo(x, y) } else path.lineTo(x, y)
        }
        drawPath(path, color, style = stroke)
    }
}

@Composable
private fun FailCard(fail: Fail, server: Server, actions: Actions) {
    val (title, text) = Words.fail(fail)
    SectionCard(stringResource(title)) {
        Note(stringResource(text, server.port))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(actions::retry) { Text(stringResource(R.string.try_again)) }
            if (fail != Fail.PHONE_OFFLINE) OutlinedButton({ actions.edit(server.id) }) { Text(stringResource(R.string.connection)) }
        }
    }
}

@Composable
private fun LoadCard(server: Server, s: Snapshot, live: Live) {
    val l = locale()
    SectionCard(stringResource(R.string.load)) {
        val load = s.load.joinToString("  ") { String.format(l, "%.2f", it) }
        Gauge(stringResource(R.string.cpu), live.rates?.cpu, server.cpuLimit, pluralStringResource(R.plurals.cores, s.cores, s.cores) + (if (load.isEmpty()) "" else " · " + stringResource(R.string.load_avg, load)))
        Gauge(stringResource(R.string.ram), s.ram, server.ramLimit, stringResource(R.string.of, Fmt.bytes(s.memTotal - s.memFree, l), Fmt.bytes(s.memTotal, l)))
        if (s.swapTotal > 0) Gauge(stringResource(R.string.swap), s.swap, null, stringResource(R.string.of, Fmt.bytes(s.swapTotal - s.swapFree, l), Fmt.bytes(s.swapTotal, l)))
        s.disks.forEach { d -> Gauge(stringResource(R.string.disk, d.mount), d.percent, server.diskLimit, stringResource(R.string.free_of, Fmt.bytes(d.free, l), Fmt.bytes(d.size, l))) }
    }
}

/** Value, bar and a mark where the alert starts. */
@Composable
private fun Gauge(label: String, value: Double?, limit: Int?, detail: String) {
    val over = limit != null && value != null && value >= limit
    val color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    val mark = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(if (value == null) "–" else "${value.toInt()}%", style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold, color = if (over) color else Color.Unspecified)
        }
        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            val h = 6.dp.toPx(); val y = size.height / 2; val r = h / 2
            drawLine(track, Offset(r, y), Offset(size.width - r, y), h, StrokeCap.Round)
            if (value != null && value > 0) drawLine(color, Offset(r, y), Offset((size.width * (value / 100).toFloat()).coerceIn(r, size.width - r), y), h, StrokeCap.Round)
            if (limit != null && limit < 100) (size.width * limit / 100f).let { drawLine(mark, Offset(it, 0f), Offset(it, size.height), 1.5.dp.toPx()) }
        }
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NetCard(live: Live) {
    val l = locale()
    SectionCard(stringResource(R.string.network)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple(Icons.Outlined.ArrowDownward, R.string.net_in, live.rates?.rx), Triple(Icons.Outlined.ArrowUpward, R.string.net_out, live.rates?.tx)).forEach { (icon, label, v) ->
                Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text(if (v == null) "–" else Fmt.speed(v, l), style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold)
                        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchedCard(server: Server, snap: Snapshot?, onTab: (Tab) -> Unit) {
    SectionCard(stringResource(R.string.watched)) {
        if (server.watched.isEmpty()) Note(stringResource(R.string.watched_none))
        server.watched.sortedBy { it.lowercase() }.forEach { u ->
            val w = snap?.watch?.get(u)
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Dot(if (w == null) MaterialTheme.colorScheme.outline else if (w.running) good else MaterialTheme.colorScheme.error)
                Text(u.removeSuffix(".service"), Modifier.weight(1f))
                if (w != null) Text(stateWord(w.active), style = MaterialTheme.typography.bodyMedium, color = if (w.running) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
        }
        TextButton({ onTab(Tab.SERVICES) }, shape = RectangleShape, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.pick_services)) }
    }
}

@Composable
fun stateWord(active: String): String = stringResource(
    when (active) {
        "active", "reloading" -> R.string.st_running
        "failed" -> R.string.st_failed
        "activating" -> R.string.st_starting
        "deactivating" -> R.string.st_stopping
        else -> R.string.st_stopped
    }
)

@Composable
private fun SystemCard(s: Snapshot) {
    SectionCard(stringResource(R.string.system)) {
        InfoRow(stringResource(R.string.hostname), s.hostname)
        InfoRow(stringResource(R.string.os), s.os)
        InfoRow(stringResource(R.string.kernel), s.kernel)
    }
}

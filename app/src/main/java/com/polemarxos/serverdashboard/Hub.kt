package com.polemarxos.serverdashboard

import android.content.Context
import android.os.SystemClock
import com.polemarxos.serverdashboard.core.*
import com.polemarxos.serverdashboard.data.DebugLog
import com.polemarxos.serverdashboard.data.Store
import com.polemarxos.serverdashboard.net.NewHostKey
import com.polemarxos.serverdashboard.net.Secret
import com.polemarxos.serverdashboard.net.Ssh
import com.polemarxos.serverdashboard.net.SshError
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

data class Point(val cpu: Float, val ram: Float)

/** What the screens show about one server. */
data class Live(
    val connected: Boolean = false,
    /** Null while connecting or connected. */
    val fail: Fail? = null,
    val snap: Snapshot? = null, val rates: Rates? = null, val trace: List<Point> = emptyList(),
    val at: Long = 0,
    val units: List<Unit_>? = null,
    /** Services with a command under way. */
    val busy: Set<String> = emptySet(),
    val active: List<Event> = emptyList(),
)

/** The one place that talks to the servers: for the open app, for the check in the background and for commands. */
object Hub {
    private lateinit var app: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _live = MutableStateFlow<Map<String, Live>>(emptyMap())
    val live: StateFlow<Map<String, Live>> = _live
    private val memories = ConcurrentHashMap<String, Memory>()
    private val lock = Mutex()
    private val checking = Mutex()

    /** The connection of the open app. */
    @Volatile private var open: Pair<String, Ssh>? = null
    /** Set while the services are on the screen. */
    @Volatile var wantUnits = false

    var pause = 5_000L
    var retryPause = 20_000L

    fun init(context: Context) {
        app = context.applicationContext
        _live.value = Store.servers.value.associate { it.id to Live(active = memory(it.id).active.values.toList()) }
    }

    private fun memory(id: String) = memories.getOrPut(id) { Store.memory(id) }
    private fun show(id: String, f: (Live) -> Live) = _live.update { it + (id to f(it[id] ?: Live())) }

    fun forget(id: String) { memories.remove(id); _live.update { it - id } }

    fun connection(s: Server): Ssh = ssh(s)
    fun why(e: Throwable): Fail = when (e) { is NewHostKey -> Fail.HOST_KEY; is SshError -> e.why; else -> Ssh.problem(e).why }

    private fun ssh(s: Server): Ssh = Ssh(s, Store.secret(s.id) ?: throw SshError(Fail.KEY_FILE, message = "No saved login"))

    // ---- one check ----

    private suspend fun check(id: String, ssh: Ssh, before: Snapshot?): Pair<Snapshot?, Fail?> {
        val s = Store.server(id) ?: throw CancellationException("Server removed")
        return try {
            val snap = Metrics.parse(ssh.run(Metrics.script(s.watched)).text)
            val rates = Metrics.rates(before, snap)
            feed(id) { srv, m, now ->
                val busy = _live.value[id]?.busy.orEmpty()
                Alerts.ok(srv, m, if (busy.isEmpty()) snap else snap.copy(watch = snap.watch - busy), rates, now)
            }
            show(id) { l ->
                l.copy(connected = true, fail = null, snap = snap, rates = rates ?: l.rates.takeIf { l.connected }, at = System.currentTimeMillis(),
                    trace = if (rates == null) l.trace else (l.trace + Point(rates.cpu.toFloat(), snap.ram.toFloat())).takeLast(60))
            }
            snap to null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            var why = if (e is Metrics.Incomplete) Fail.OTHER else why(e)
            if (why.away && !phoneOnline()) why = Fail.PHONE_OFFLINE
            DebugLog.log("check: $why ${e.javaClass.simpleName}: ${e.message}")
            feed(id) { srv, m, now -> Alerts.failed(srv, m, why, now) }
            show(id) { it.copy(connected = false, fail = why, rates = null) }
            null to why
        }
    }

    private suspend fun feed(id: String, step: (Server, Memory, Long) -> Pair<Memory, List<Event>>) = lock.withLock {
        val s = Store.server(id) ?: return@withLock
        val old = memory(id)
        val (new, events) = step(s, old, System.currentTimeMillis())
        remember(id, old, new)
        if (events.isNotEmpty()) { Store.add(events); if (Store.settings.value.alerts) Notify.show(app, events) }
    }

    private fun remember(id: String, old: Memory, new: Memory) {
        memories[id] = new
        if (new.kept() != old.kept()) Store.setMemory(id, new)
        show(id) { it.copy(active = new.active.values.toList()) }
    }

    /** A server that does not answer is news only when the phone itself has internet. */
    private suspend fun phoneOnline(): Boolean = withContext(Dispatchers.IO) { onlineProbe() }

    var onlineProbe: () -> Boolean = {
        listOf("1.1.1.1" to 443, "8.8.8.8" to 443, "github.com" to 443).any { (h, p) ->
            runCatching { Socket().use { it.connect(InetSocketAddress(h, p), 4_000) } }.isSuccess
        }
    }

    // ---- while the app is open ----

    /** Runs until it is cancelled. Stops by itself when trying again cannot help. */
    suspend fun watch(id: String) {
        val s = Store.server(id) ?: return
        show(id) { it.copy(fail = null, connected = false, trace = emptyList(), rates = null) }
        val ssh = try { ssh(s) } catch (e: SshError) { show(id) { it.copy(fail = e.why) }; return }
        open = id to ssh
        try {
            var before: Snapshot? = null
            var unitsAt = -60_000L
            while (true) {
                val (snap, fail) = check(id, ssh, before)
                before = snap
                if (fail == Fail.LOGIN || fail == Fail.HOST_KEY || fail == Fail.KEY_FILE) return
                val now = SystemClock.elapsedRealtime()
                if (snap != null && wantUnits && now - unitsAt > 9_000) { units(id, ssh); unitsAt = now }
                // The second check comes sooner, so that CPU and network do not stay empty.
                delay(if (snap != null && _live.value[id]?.rates == null) minOf(1_500L, pause) else pause)
            }
        } finally {
            if (open?.second === ssh) open = null
            withContext(NonCancellable + Dispatchers.IO) { ssh.close() }
        }
    }

    private suspend fun units(id: String, ssh: Ssh) {
        try {
            val u = Services.parse(ssh.run(Services.LIST).text)
            show(id) { it.copy(units = u) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { DebugLog.log("services: ${e.message}") }
    }

    suspend fun refreshUnits(id: String) { open?.takeIf { it.first == id }?.let { units(id, it.second) } }

    // ---- in the background ----

    /** Checks every server now, and again within the same run when something looks wrong. */
    suspend fun checkAll() = checking.withLock {
        for (s in Store.servers.value) {
            // The open app is looking at it already.
            if (open?.first != s.id) runCatching { checkOne(s) }.onFailure { if (it is CancellationException) throw it; DebugLog.error("background", it) }
            Store.setChecked(s.id, System.currentTimeMillis())
        }
    }

    private suspend fun checkOne(s: Server) {
        lock.withLock { memories[s.id] = memory(s.id).kept() }
        val ssh = try { ssh(s) } catch (e: SshError) { show(s.id) { it.copy(fail = e.why) }; return }
        try {
            var before: Snapshot? = null
            for (round in 1..6) {
                val (snap, fail) = check(s.id, ssh, before)
                if (fail != null && !fail.away) return
                val sure = !memory(s.id).unsure
                if (fail != null && sure) return
                if (snap != null && before != null && sure) return
                before = snap
                if (round < 6) delay(if (fail != null) retryPause else pause)
            }
        } finally { withContext(NonCancellable + Dispatchers.IO) { ssh.close() } }
    }

    // ---- commands ----

    /** Null when it worked, else the server's own words. On a connection of its own, so leaving the app does not cut it off. */
    suspend fun act(id: String, verb: Services.Verb, unit: String): String? {
        val s = Store.server(id) ?: return ""
        show(id) { it.copy(busy = it.busy + unit) }
        try {
            val a = ssh(s).use { it.run(Services.command(verb, unit), 120_000) }
            DebugLog.log("$verb: exit ${a.code}")
            if (a.code != 0) return a.text.trim().ifEmpty { "exit ${a.code}" }
            if (verb == Services.Verb.STOP) lock.withLock {
                val m = memory(id)
                remember(id, m, Alerts.expected(Store.server(id) ?: s, m, unit, System.currentTimeMillis()))
            }
            return null
        } finally {
            show(id) { it.copy(busy = it.busy - unit) }
            refreshUnits(id)
        }
    }

    suspend fun logs(id: String, unit: String): String {
        val s = Store.server(id) ?: return ""
        val o = open?.takeIf { it.first == id }?.second
        return if (o != null) o.run(Services.logs(unit)).text else ssh(s).use { it.run(Services.logs(unit)).text }
    }

    /** Tries a login that is not saved yet. Throws NewHostKey or SshError. */
    suspend fun tryLogin(s: Server, secret: Secret): Snapshot = Ssh(s, secret).use { Metrics.parse(it.run(Metrics.script(emptyList())).text) }
}

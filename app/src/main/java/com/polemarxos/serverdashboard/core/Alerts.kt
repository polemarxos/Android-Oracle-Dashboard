package com.polemarxos.serverdashboard.core

import org.json.JSONArray
import org.json.JSONObject

enum class Kind { OFFLINE, LOGIN, HOST_KEY, CPU, RAM, DISK, FAILED, DOWN, RESTARTED, REBOOT }

/** One entry of the list and one notification. Only facts, the words come from the resources of the current language. */
data class Event(val server: String, val name: String, val at: Long, val kind: Kind, val problem: Boolean, val arg: String = "", val value: Int = 0, val limit: Int = 0) {
    val key get() = Alerts.key(kind, arg)
    fun json(): JSONObject = JSONObject().put("s", server).put("n", name).put("t", at).put("k", kind.name).put("p", problem).put("a", arg).put("v", value).put("l", limit)

    companion object {
        fun of(o: JSONObject): Event? = runCatching {
            Event(o.getString("s"), o.getString("n"), o.getLong("t"), Kind.valueOf(o.getString("k")), o.getBoolean("p"), o.optString("a"), o.optInt("v"), o.optInt("l"))
        }.getOrNull()
    }
}

/** Why a check failed. Only [away] means that the server itself does not answer. */
enum class Fail(val away: Boolean = false) { PHONE_OFFLINE, NAME(true), SILENT(true), REFUSED(true), BROKEN(true), LOGIN, HOST_KEY, KEY_FILE, OTHER }

/**
 * What is wrong right now and what the last check saw. [active] and the rest of the first line are kept on the phone;
 * the counters live only in memory, so that a failure of yesterday never adds up with one of today.
 */
data class Memory(
    val active: Map<String, Event> = emptyMap(), val bootId: String = "", val restarts: Map<String, Int> = emptyMap(), val restartsTold: Map<String, Long> = emptyMap(),
    val failures: Int = 0, val cpu: Int = 0, val ram: Int = 0, val down: Map<String, Int> = emptyMap(),
) {
    /** Something looks wrong but is not certain yet: check again soon. */
    val unsure get() = (failures in 1 until Alerts.FAILURES) || (cpu in 1 until Alerts.CPU) || (ram in 1 until Alerts.RAM) || down.any { it.value < Alerts.DOWN && Alerts.key(Kind.DOWN, it.key) !in active }

    fun kept() = copy(failures = 0, cpu = 0, ram = 0, down = emptyMap())

    fun json(): JSONObject = JSONObject().put("active", JSONArray(active.values.map { it.json() })).put("boot", bootId)
        .put("restarts", JSONObject(restarts)).put("told", JSONObject(restartsTold))

    companion object {
        fun of(o: JSONObject): Memory = Memory(
            o.optJSONArray("active").let { a -> if (a == null) emptyMap() else List(a.length()) { Event.of(a.getJSONObject(it)) }.filterNotNull().associateBy { it.key } },
            o.optString("boot"),
            o.optJSONObject("restarts")?.let { m -> m.keys().asSequence().associateWith { m.getInt(it) } }.orEmpty(),
            o.optJSONObject("told")?.let { m -> m.keys().asSequence().associateWith { m.getLong(it) } }.orEmpty(),
        )
    }
}

/**
 * Decides when to notify, with the limits of the Windows version: once when a problem starts, once when it is over,
 * and never for a short spike.
 */
object Alerts {
    const val FAILURES = 2
    const val CPU = 3
    const val RAM = 2
    const val DOWN = 2
    private const val MARGIN = 5
    private const val TELL_AGAIN = 3_600_000L

    fun key(kind: Kind, arg: String = "") = if (arg.isEmpty()) kind.name else "${kind.name}:$arg"

    private class Step(val s: Server, val now: Long, m: Memory) {
        val active = LinkedHashMap(m.active)
        val events = mutableListOf<Event>()

        fun raise(kind: Kind, arg: String = "", value: Int = 0, limit: Int = 0) {
            val e = Event(s.id, s.name, now, kind, true, arg, value, limit)
            if (e.key !in active) { active[e.key] = e; events += e }
        }

        fun clear(kind: Kind, arg: String = "", value: Int = 0, quiet: Boolean = false) {
            if (active.remove(key(kind, arg)) != null && !quiet) events += Event(s.id, s.name, now, kind, false, arg, value)
        }

        fun tell(kind: Kind, arg: String = "", value: Int = 0) { events += Event(s.id, s.name, now, kind, true, arg, value) }

        fun args(kind: Kind) = active.values.filter { it.kind == kind }.map { it.arg }
    }

    fun failed(s: Server, m: Memory, why: Fail, now: Long): Pair<Memory, List<Event>> {
        val x = Step(s, now, m)
        var failures = m.failures
        when {
            why.away -> {
                failures++
                if (failures >= FAILURES && s.alertOffline) x.raise(Kind.OFFLINE)
            }
            // It answers, so it is not down, but nothing more can be seen.
            why == Fail.LOGIN -> { failures = 0; x.clear(Kind.OFFLINE); x.raise(Kind.LOGIN) }
            why == Fail.HOST_KEY -> { failures = 0; x.raise(Kind.HOST_KEY) }
        }
        return m.copy(active = x.active, failures = failures) to x.events
    }

    fun ok(s: Server, m: Memory, snap: Snapshot, rates: Rates?, now: Long): Pair<Memory, List<Event>> {
        val x = Step(s, now, m)
        x.clear(Kind.OFFLINE); x.clear(Kind.LOGIN); x.clear(Kind.HOST_KEY)
        if (m.bootId.isNotEmpty() && snap.bootId.isNotEmpty() && m.bootId != snap.bootId) x.tell(Kind.REBOOT, value = (snap.uptime / 60).toInt())

        var cpu = m.cpu
        if (rates != null) {
            val v = rates.cpu.toInt()
            if (rates.cpu >= s.cpuLimit) { cpu++; if (cpu >= CPU) x.raise(Kind.CPU, value = v, limit = s.cpuLimit) }
            else { cpu = 0; if (rates.cpu < s.cpuLimit - MARGIN) x.clear(Kind.CPU, value = v) }
        }
        var ram = m.ram
        if (snap.ram >= s.ramLimit) { ram++; if (ram >= RAM) x.raise(Kind.RAM, value = snap.ram.toInt(), limit = s.ramLimit) }
        else { ram = 0; if (snap.ram < s.ramLimit - MARGIN) x.clear(Kind.RAM, value = snap.ram.toInt()) }

        for (d in snap.disks) {
            if (d.percent >= s.diskLimit) x.raise(Kind.DISK, d.mount, d.percent.toInt(), s.diskLimit)
            else if (d.percent < s.diskLimit - MARGIN) x.clear(Kind.DISK, d.mount, d.percent.toInt())
        }
        x.args(Kind.DISK).filter { a -> snap.disks.none { it.mount == a } }.forEach { x.clear(Kind.DISK, it, quiet = true) }

        // A watched service that failed is told once, as a watched service.
        val failed = if (s.alertFailed) snap.failed.filter { it !in s.watched } else emptyList()
        failed.forEach { x.raise(Kind.FAILED, it) }
        x.args(Kind.FAILED).filter { it !in failed }.forEach { x.clear(Kind.FAILED, it, quiet = it in snap.failed) }

        val down = HashMap<String, Int>()
        val restarts = HashMap<String, Int>(); val told = HashMap<String, Long>()
        for (u in s.watched) {
            m.restartsTold[u]?.let { told[u] = it }
            val w = snap.watch[u]
            if (w == null) { m.restarts[u]?.let { restarts[u] = it }; continue }
            if (w.running) x.clear(Kind.DOWN, u)
            else {
                down[u] = (m.down[u] ?: 0) + 1
                if (down[u]!! >= DOWN) x.raise(Kind.DOWN, u)
            }
            // systemd counts how often it had to bring the service back by itself: catches what happened between two checks.
            val before = m.restarts[u]
            restarts[u] = w.restarts
            if (before != null && w.restarts > before && m.bootId == snap.bootId) {
                val last = told[u]
                if (last != null && now - last in 0 until TELL_AGAIN) restarts[u] = before // tell them all together later
                else { told[u] = now; x.tell(Kind.RESTARTED, u, w.restarts - before) }
            }
        }
        x.args(Kind.DOWN).filter { it !in s.watched }.forEach { x.clear(Kind.DOWN, it, quiet = true) }
        return Memory(x.active, snap.bootId.ifEmpty { m.bootId }, restarts, told, 0, cpu, ram, down) to x.events
    }

    /** The user stopped it in the app: it is down, but that is no news. */
    fun expected(s: Server, m: Memory, unit: String, now: Long): Memory =
        if (unit !in s.watched) m else Event(s.id, s.name, now, Kind.DOWN, true, unit).let { e -> if (e.key in m.active) m else m.copy(active = m.active + (e.key to e)) }
}

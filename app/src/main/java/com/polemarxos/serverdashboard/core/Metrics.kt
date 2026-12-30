package com.polemarxos.serverdashboard.core

/** Everything is read with one command per check, so the server does very little work. */
object Metrics {
    private const val SCRIPT = "export LC_ALL=C; " +
        "echo '##STAT'; grep '^cpu' /proc/stat; " +
        "echo '##MEM'; grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo; " +
        "echo '##UP'; cat /proc/uptime; " +
        "echo '##LOAD'; cat /proc/loadavg; " +
        "echo '##DF'; df -P -B1 -x tmpfs -x devtmpfs -x overlay -x squashfs -x efivarfs 2>/dev/null; " +
        "echo '##NET'; cat /proc/net/dev; " +
        "echo '##HOST'; hostname; uname -r; " +
        "echo '##BOOT'; cat /proc/sys/kernel/random/boot_id; " +
        "echo '##OS'; (. /etc/os-release 2>/dev/null && echo \"\$PRETTY_NAME\"); " +
        "echo '##FAILED'; systemctl --failed --no-legend --plain --no-pager 2>/dev/null; "

    fun script(watched: Collection<String>): String {
        val units = watched.filter(Services::valid).sorted()
        val watch = if (units.isEmpty()) "" else
            "echo '##WATCH'; for u in ${units.joinToString(" ") { Services.quote(it) }}; do echo \"@\$u\"; systemctl show -p ActiveState -p SubState -p NRestarts -- \"\$u\" 2>/dev/null; done; "
        return "$SCRIPT${watch}echo '##END'"
    }

    class Incomplete : Exception("The server's answer was not complete")

    fun parse(text: String): Snapshot {
        val sec = sections(text)
        if ("END" !in sec) throw Incomplete()
        fun of(k: String) = sec[k].orEmpty()

        var total = 0L; var idle = 0L; var cores = 0
        for (l in of("STAT")) {
            val t = tokens(l)
            if (t[0] == "cpu") {
                // user nice system idle iowait irq softirq steal (guest is already inside user)
                total = t.drop(1).take(8).sumOf { it.toLongOrNull() ?: 0 }
                idle = (t.getOrNull(4)?.toLongOrNull() ?: 0) + (t.getOrNull(5)?.toLongOrNull() ?: 0)
            } else cores++
        }
        val mem = of("MEM").map(::tokens).filter { it.size >= 2 }.associate { it[0].trimEnd(':') to (it[1].toLongOrNull() ?: 0L) * 1024 }
        var rx = 0L; var tx = 0L
        for (l in of("NET")) {
            val c = l.indexOf(':')
            if (c < 0 || l.take(c).trim() == "lo") continue
            val t = tokens(l.substring(c + 1))
            if (t.size < 9) continue
            rx += t[0].toLongOrNull() ?: 0; tx += t[8].toLongOrNull() ?: 0
        }
        return Snapshot(
            total, idle, cores, mem["MemTotal"] ?: 0, mem["MemAvailable"] ?: 0, mem["SwapTotal"] ?: 0, mem["SwapFree"] ?: 0,
            of("UP").firstOrNull()?.let { tokens(it)[0].toDoubleOrNull() } ?: 0.0,
            of("LOAD").firstOrNull()?.let { tokens(it).take(3).mapNotNull(String::toDoubleOrNull) }.orEmpty(),
            disks(of("DF")), rx, tx,
            of("HOST").getOrNull(0)?.trim().orEmpty(), of("HOST").getOrNull(1)?.trim().orEmpty(), of("OS").firstOrNull()?.trim().orEmpty(),
            of("BOOT").firstOrNull()?.trim().orEmpty(),
            of("FAILED").mapNotNull { tokens(bullet(it)).firstOrNull() }, watch(of("WATCH")),
        )
    }

    private fun watch(lines: List<String>): Map<String, Watch> {
        val out = LinkedHashMap<String, Watch>()
        var unit = ""
        for (l in lines) {
            if (l.startsWith("@")) { unit = l.drop(1).trim(); out[unit] = Watch("", "", 0); continue }
            val w = out[unit] ?: continue
            val v = l.substringAfter('=').trim()
            out[unit] = when (l.substringBefore('=')) {
                "ActiveState" -> w.copy(active = v)
                "SubState" -> w.copy(sub = v)
                "NRestarts" -> w.copy(restarts = v.toIntOrNull() ?: 0)
                else -> w
            }
        }
        // Without an answer about a service nothing is claimed about it.
        return out.filterValues { it.active.isNotEmpty() }
    }

    fun disks(lines: List<String>): List<Disk> = lines.mapNotNull { l ->
        val t = tokens(l)
        val size = t.getOrNull(1)?.toLongOrNull() ?: 0
        if (t.size < 6 || size <= 0) null
        else Disk(t.drop(5).joinToString(" "), t[0], size, t[2].toLongOrNull() ?: 0, t[3].toLongOrNull() ?: 0)
    }.groupBy { it.device }.map { (_, g) -> g.minBy { it.mount.length } }.sortedBy { it.mount } // the same device mounted many times: the shortest path

    /** The server's own clock (uptime) measures the time between two checks, so a slow line changes nothing. */
    fun rates(a: Snapshot?, b: Snapshot): Rates? {
        if (a == null || a.bootId != b.bootId) return null
        val total = b.cpuTotal - a.cpuTotal
        val secs = b.uptime - a.uptime
        if (total <= 0 || secs < 0.2) return null
        val busy = total - (b.cpuIdle - a.cpuIdle)
        return Rates((busy * 100.0 / total).coerceIn(0.0, 100.0), maxOf(0, b.rx - a.rx) / secs, maxOf(0, b.tx - a.tx) / secs)
    }

    private fun sections(text: String): Map<String, List<String>> {
        val out = HashMap<String, MutableList<String>>()
        var cur: MutableList<String>? = null
        for (l in text.replace("\r", "").split('\n')) {
            if (l.startsWith("##")) cur = mutableListOf<String>().also { out[l.drop(2).trim()] = it }
            else if (l.isNotBlank()) cur?.add(l)
        }
        return out
    }

    fun tokens(l: String) = l.split(' ', '\t').filter { it.isNotEmpty() }
    fun bullet(l: String) = l.trimStart(' ', '●', '*', '×')
}

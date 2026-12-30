package com.polemarxos.serverdashboard.core

/** systemd services: list, safe commands, logs. */
object Services {
    const val LIST = "LC_ALL=C systemctl list-units --type=service --all --no-legend --plain --no-pager 2>/dev/null"

    enum class Verb { START, STOP, RESTART }

    // Letters, digits and the few symbols systemd allows. No quotes, spaces or shell characters.
    private val name = Regex("[A-Za-z0-9@._:\\-\\\\]{1,200}\\.service")

    fun valid(unit: String) = name.matches(unit)

    fun parse(text: String): List<Unit_> = text.replace("\r", "").split('\n').mapNotNull { l ->
        val t = Metrics.tokens(Metrics.bullet(l))
        if (t.size < 4 || !t[0].endsWith(".service")) null else Unit_(t[0], t[1], t[2], t[3], t.drop(4).joinToString(" "))
    }.sortedBy { it.name.lowercase() }

    /** sudo -n fails at once instead of waiting for a password. */
    fun command(verb: Verb, unit: String): String {
        require(valid(unit))
        return "LC_ALL=C sudo -n systemctl ${verb.name.lowercase()} -- ${quote(unit)} 2>&1"
    }

    fun logs(unit: String, lines: Int = 200): String {
        require(valid(unit))
        val q = quote(unit)
        return "(sudo -n journalctl -u $q -n $lines --no-pager -o short-iso 2>/dev/null || journalctl -u $q -n $lines --no-pager -o short-iso) 2>&1"
    }

    /** Stopping one of these cuts the app off from the server. */
    fun carriesUs(unit: String) = unit.substringBefore('.').substringBefore('@') in setOf("ssh", "sshd", "systemd-networkd", "NetworkManager", "networking", "wg-quick", "tailscaled")

    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
}

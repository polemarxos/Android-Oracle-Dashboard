package com.polemarxos.serverdashboard.core

import java.util.Locale

object Fmt {
    fun bytes(v: Long, l: Locale): String {
        var x = maxOf(0L, v).toDouble(); var i = 0
        while (x >= 1024 && i < 4) { x /= 1024; i++ }
        return String.format(l, if (i == 0 || x >= 10) "%.0f" else "%.1f", x) + " " + listOf("B", "KB", "MB", "GB", "TB")[i]
    }

    /** Network speed in bits, like the providers. */
    fun speed(bytes: Double, l: Locale): String {
        val b = maxOf(0.0, bytes) * 8
        return when {
            b >= 1e9 -> String.format(l, "%.1f Gbps", b / 1e9)
            b >= 1e6 -> String.format(l, "%.1f Mbps", b / 1e6)
            b >= 1e3 -> String.format(l, "%.0f Kbps", b / 1e3)
            else -> String.format(l, "%.0f bps", b)
        }
    }

    /** Host as typed by the user: also "ubuntu@1.2.3.4", "ssh://host:2222". Null when it cannot be one. */
    fun address(text: String): Triple<String?, String, Int?>? {
        var t = text.trim().removePrefix("ssh://").trimEnd('/')
        val user = if ('@' in t) t.substringBefore('@').also { t = t.substringAfter('@') } else null
        var port: Int? = null
        Regex("^\\[(.+)](?::(\\d+))?$").find(t)?.let { t = it.groupValues[1]; port = it.groupValues[2].toIntOrNull() }
            ?: if (t.count { it == ':' } == 1) { port = t.substringAfter(':').toIntOrNull() ?: return null; t = t.substringBefore(':') } else Unit
        if (port != null && port !in 1..65535) return null
        val ok = Regex("[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?").matches(t) || (':' in t && Regex("[0-9A-Fa-f:.]+(%\\w+)?").matches(t))
        return if (ok) Triple(user, t, port) else null
    }
}

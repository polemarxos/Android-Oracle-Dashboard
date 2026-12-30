package com.polemarxos.serverdashboard

import android.content.Context
import com.polemarxos.serverdashboard.core.*

/** Events and errors in the language of the app. */
object Words {
    private fun unit(e: Event) = e.arg.removeSuffix(".service")

    fun title(c: Context, e: Event): String = when (e.kind) {
        Kind.OFFLINE -> c.getString(if (e.problem) R.string.ev_offline else R.string.ev_offline_ok)
        Kind.LOGIN -> c.getString(if (e.problem) R.string.ev_login else R.string.ev_login_ok)
        Kind.HOST_KEY -> c.getString(if (e.problem) R.string.ev_hostkey else R.string.ev_hostkey_ok)
        Kind.CPU -> c.getString(if (e.problem) R.string.ev_cpu else R.string.ev_cpu_ok, e.value)
        Kind.RAM -> c.getString(if (e.problem) R.string.ev_ram else R.string.ev_ram_ok, e.value)
        Kind.DISK -> c.getString(if (e.problem) R.string.ev_disk else R.string.ev_disk_ok, e.arg, e.value)
        Kind.FAILED -> c.getString(if (e.problem) R.string.ev_failed else R.string.ev_failed_ok, unit(e))
        Kind.DOWN -> c.getString(if (e.problem) R.string.ev_down else R.string.ev_down_ok, unit(e))
        Kind.RESTARTED -> c.getString(R.string.ev_restarted, unit(e))
        Kind.REBOOT -> c.getString(R.string.ev_reboot)
    }

    /** Second line, or null when the title says it all. */
    fun detail(c: Context, e: Event): String? = when {
        e.kind == Kind.RESTARTED -> c.resources.getQuantityString(R.plurals.ev_restarted_text, e.value, e.value)
        e.kind == Kind.REBOOT -> c.getString(R.string.ev_reboot_text, uptime(c, e.value * 60.0))
        !e.problem -> null
        e.limit > 0 -> c.getString(R.string.ev_limit, e.limit)
        e.kind == Kind.OFFLINE -> c.getString(R.string.ev_offline_text)
        e.kind == Kind.LOGIN -> c.getString(R.string.ev_login_text)
        e.kind == Kind.HOST_KEY -> c.getString(R.string.ev_hostkey_text)
        else -> null
    }

    fun fail(f: Fail): Pair<Int, Int> = when (f) {
        Fail.PHONE_OFFLINE -> R.string.f_phone to R.string.f_phone_text
        Fail.NAME -> R.string.f_silent to R.string.f_name_text
        Fail.SILENT -> R.string.f_silent to R.string.f_silent_text
        Fail.REFUSED -> R.string.f_silent to R.string.f_refused_text
        Fail.BROKEN -> R.string.f_silent to R.string.f_broken_text
        Fail.LOGIN -> R.string.f_login to R.string.f_login_text
        Fail.HOST_KEY -> R.string.f_hostkey to R.string.f_hostkey_text
        Fail.KEY_FILE -> R.string.f_key to R.string.f_key_text
        Fail.OTHER -> R.string.f_other to R.string.f_other_text
    }

    fun uptime(c: Context, seconds: Double): String {
        val m = (seconds / 60).toLong()
        return when {
            m >= 1440 -> c.getString(R.string.dur_dh, m / 1440, m % 1440 / 60)
            m >= 60 -> c.getString(R.string.dur_hm, m / 60, m % 60)
            else -> c.getString(R.string.dur_m, m)
        }
    }
}

package com.polemarxos.serverdashboard.ui

import com.polemarxos.serverdashboard.core.*
import com.polemarxos.serverdashboard.addon.Addon
import com.polemarxos.serverdashboard.addon.Newer
import com.polemarxos.serverdashboard.data.Settings

enum class Tab { STATUS, SERVICES, TERMINAL, ADDONS, SETTINGS, ALERTS }

/** What the user typed about a server. */
data class Form(
    val id: String = "", val name: String = "", val host: String = "", val port: String = "22", val user: String = "ubuntu",
    val withKey: Boolean = true, val password: String = "",
    val cpu: Int = 90, val ram: Int = 90, val disk: Int = 90, val offline: Boolean = true, val failed: Boolean = true,
) {
    companion object {
        fun of(s: Server) = Form(s.id, s.name, s.host, s.port.toString(), s.user, s.withKey, "", s.cpuLimit, s.ramLimit, s.diskLimit, s.alertOffline, s.alertFailed)
    }
}

/** What the app answers to it. */
data class FormUi(
    val busy: Boolean = false, val keyName: String = "", val wantsPassphrase: Boolean = false,
    /** Resource of the problem with the key file. */
    val keyError: Int? = null,
    val fail: Fail? = null,
    /** "algorithm SHA256" waiting for a yes. */
    val newHostKey: String? = null,
)

data class LogUi(val unit: String, val text: String? = null, val fail: Boolean = false)

/** What the phone allows for the checks in the background. */
data class Phone(val notifications: Boolean = true, val battery: Boolean = true, val xiaomi: Boolean = false)

data class AddonsUi(
    val all: List<Addon> = emptyList(), val newer: Map<String, Newer> = emptyMap(), val hasKey: Boolean = false, val busy: Boolean = false,
    /** Unpacked and waiting for a yes. */
    val pending: Addon? = null,
    val error: Int? = null,
    /** Page on the screen. */
    val open: Pair<Addon, Int>? = null,
)

interface Actions {
    fun select(id: String) {}
    fun retry() {}
    fun edit(id: String?) {}
    fun closeForm() {}
    fun pickKey() {}
    fun submit(f: Form) {}
    fun acceptHostKey(f: Form) {}
    fun forgetHostKey(f: Form) {}
    fun dismissHostKey() {}
    fun remove(id: String) {}
    fun act(verb: Services.Verb, unit: String) {}
    fun watchService(unit: String, on: Boolean) {}
    fun openLogs(unit: String) {}
    fun closeLogs() {}
    fun copy(text: String) {}
    fun closeMessage() {}
    fun setAlerts(on: Boolean) {}
    fun setEvery(minutes: Int) {}
    fun checkNow() {}
    fun testNotification() {}
    fun allowNotifications() {}
    fun allowBattery() {}
    fun openAutostart() {}
    fun clearEvents() {}
    fun updateSettings(f: (Settings) -> Settings) {}
    fun setLanguage(tag: String) {}
    fun checkUpdate() {}
    fun openWebsite() {}
    fun clearLog() {}
    fun startShell(cols: Int, rows: Int) {}
    fun endShell() {}
    fun pickAddon() {}
    fun acceptAddon() {}
    fun refuseAddon() {}
    fun closeAddonError() {}
    fun removeAddon(id: String) {}
    fun openAddon(id: String, page: Int) {}
    fun closeAddon() {}
    fun checkAddons() {}
    fun updateAddon(a: Addon) {}
    fun setGithubKey(key: String) {}

    object None : Actions
}

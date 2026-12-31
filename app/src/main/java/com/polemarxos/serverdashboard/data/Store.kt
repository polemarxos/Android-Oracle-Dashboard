package com.polemarxos.serverdashboard.data

import android.content.Context
import android.content.SharedPreferences
import com.polemarxos.serverdashboard.core.Event
import com.polemarxos.serverdashboard.core.Memory
import com.polemarxos.serverdashboard.core.Server
import com.polemarxos.serverdashboard.net.Secret
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class Settings(
    val theme: ThemeMode = ThemeMode.SYSTEM, val dynamicColor: Boolean = false, val autoUpdate: Boolean = true,
    /** Off: no notifications and nothing runs once the app is left. */
    val alerts: Boolean = false,
    /** Minutes between the checks while the app is closed. */
    val every: Int = 15,
    /** Text size of the terminal. */
    val font: Int = 13,
)

/** Everything that stays on the phone. */
object Store {
    private lateinit var p: SharedPreferences
    private val _servers = MutableStateFlow<List<Server>>(emptyList())
    private val _selected = MutableStateFlow("")
    private val _events = MutableStateFlow<List<Event>>(emptyList())
    private val _settings = MutableStateFlow(Settings())
    private val _checked = MutableStateFlow<Map<String, Long>>(emptyMap())
    val servers: StateFlow<List<Server>> = _servers
    val selected: StateFlow<String> = _selected
    val events: StateFlow<List<Event>> = _events
    val settings: StateFlow<Settings> = _settings
    /** When the check in the background last ran for each server. */
    val checked: StateFlow<Map<String, Long>> = _checked

    fun init(context: Context) {
        p = context.getSharedPreferences("dashboard", Context.MODE_PRIVATE)
        _servers.value = list("servers") { Server.of(it) }
        _events.value = list("events") { Event.of(it) }
        _selected.value = p.getString("selected", "").orEmpty().let { id -> if (_servers.value.any { it.id == id }) id else _servers.value.firstOrNull()?.id.orEmpty() }
        _settings.value = Settings(
            runCatching { ThemeMode.valueOf(p.getString("theme", "")!!) }.getOrDefault(ThemeMode.SYSTEM),
            p.getBoolean("dynamic", false), p.getBoolean("autoUpdate", true), p.getBoolean("alerts", false), p.getInt("every", 15).coerceAtLeast(15), p.getInt("font", 13),
        )
        _checked.value = _servers.value.associate { it.id to p.getLong("checked_${it.id}", 0) }.filterValues { it > 0 }
        DebugLog.hosts = _servers.value.map { it.host }
    }

    private fun <T : Any> list(key: String, read: (JSONObject) -> T?): List<T> = runCatching {
        val a = JSONArray(p.getString(key, "[]"))
        List(a.length()) { i -> runCatching { read(a.getJSONObject(i)) }.getOrNull() }.filterNotNull()
    }.getOrDefault(emptyList())

    fun server(id: String) = _servers.value.find { it.id == id }

    @Synchronized
    fun save(s: Server, secret: Secret? = null) {
        val e = p.edit()
        if (secret != null) {
            val o = JSONObject().put("password", secret.password)
            if (secret.key != null) o.put("key", Base64.getEncoder().encodeToString(secret.key))
            e.putString("secret_${s.id}", Vault.lock(o.toString()))
        }
        val all = _servers.value
        servers(e, if (all.any { it.id == s.id }) all.map { if (it.id == s.id) s else it } else all + s)
        e.apply()
        if (_selected.value.isEmpty()) select(s.id)
    }

    /** Changes one server as it is now, not as some screen last saw it. */
    @Synchronized
    fun change(id: String, f: (Server) -> Server) { server(id)?.let { save(f(it)) } }

    private fun servers(e: SharedPreferences.Editor, all: List<Server>) {
        e.putString("servers", JSONArray(all.map { it.json() }).toString())
        _servers.value = all
        DebugLog.hosts = all.map { it.host }
    }

    @Synchronized
    fun remove(id: String) {
        val e = p.edit()
        servers(e, _servers.value.filter { it.id != id })
        _events.value = _events.value.filter { it.server != id }
        e.putString("events", JSONArray(_events.value.map { it.json() }).toString())
        listOf("secret_", "memory_", "checked_").forEach { e.remove(it + id) }
        e.apply()
        _checked.value -= id
        if (_selected.value == id) select(_servers.value.firstOrNull()?.id.orEmpty())
    }

    fun select(id: String) { _selected.value = id; p.edit().putString("selected", id).apply() }

    fun secret(id: String): Secret? = p.getString("secret_$id", null)?.let(Vault::unlock)?.let { t ->
        val o = JSONObject(t)
        Secret(o.optString("key").ifEmpty { null }?.let { Base64.getDecoder().decode(it) }, o.optString("password"))
    }

    fun memory(id: String): Memory = runCatching { Memory.of(JSONObject(p.getString("memory_$id", "{}")!!)) }.getOrDefault(Memory())
    fun setMemory(id: String, m: Memory) = p.edit().putString("memory_$id", m.json().toString()).apply()

    @Synchronized
    fun add(events: List<Event>) {
        if (events.isEmpty()) return
        _events.value = (events.reversed() + _events.value).take(300)
        p.edit().putString("events", JSONArray(_events.value.map { it.json() }).toString()).apply()
    }

    @Synchronized
    fun clearEvents() { _events.value = emptyList(); p.edit().remove("events").apply() }

    fun setChecked(id: String, at: Long) { _checked.value += id to at; p.edit().putLong("checked_$id", at).apply() }

    fun update(f: (Settings) -> Settings) {
        val s = f(_settings.value); _settings.value = s
        p.edit().putString("theme", s.theme.name).putBoolean("dynamic", s.dynamicColor).putBoolean("autoUpdate", s.autoUpdate).putBoolean("alerts", s.alerts).putInt("every", s.every).putInt("font", s.font).apply()
    }

    fun lastUpdateCheck() = p.getLong("updateCheck", 0)
    fun setLastUpdateCheck(t: Long) = p.edit().putLong("updateCheck", t).apply()
}

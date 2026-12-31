package com.polemarxos.serverdashboard.addon

import android.content.Context
import com.polemarxos.serverdashboard.data.DebugLog
import com.polemarxos.serverdashboard.data.Vault
import com.polemarxos.serverdashboard.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class Page(val title: String, val file: String, val scripts: List<String>)
data class Source(val repo: String, val asset: String, val prefix: String)
data class Addon(val id: String, val name: String, val version: String, val author: String, val text: String, val pages: List<Page>, val source: Source?)
data class Newer(val version: String, val api: String, val sha256: String)

class BadAddon(val why: Why) : Exception(why.name) {
    enum class Why { NOT_ADDON, WINDOWS_ONLY, TOO_NEW, TOO_BIG, CHANGED }
}

/**
 * Add-ons: a zip with addon.json, the same one as on Windows. There an add-on is a DLL; here it is web pages, named in
 * an extra "android" part, so that one zip can serve both. Guide: docs/ADDONS.md
 */
object Addons {
    const val SDK = 1
    private const val MAX = 60L * 1024 * 1024
    private lateinit var dir: File
    private lateinit var app: Context
    private val _all = MutableStateFlow<List<Addon>>(emptyList())
    val all: StateFlow<List<Addon>> = _all
    private val _newer = MutableStateFlow<Map<String, Newer>>(emptyMap())
    val newer: StateFlow<Map<String, Newer>> = _newer
    private val _hasKey = MutableStateFlow(false)
    val hasKey: StateFlow<Boolean> = _hasKey
    private val prefs get() = app.getSharedPreferences("addons", Context.MODE_PRIVATE)

    fun init(context: Context) {
        app = context.applicationContext
        dir = File(app.filesDir, "addons").apply { mkdirs() }
        // Halves of an installation that was cut off.
        dir.listFiles()?.filter { it.name.startsWith(".") }?.forEach { it.deleteRecursively() }
        _hasKey.value = prefs.contains("githubKey")
        read()
    }

    private fun read() {
        _all.value = dir.listFiles().orEmpty().filter { !it.name.startsWith(".") }.mapNotNull { d ->
            runCatching { parse(File(d, "addon.json").readText()).takeIf { it.id == d.name } }.onFailure { DebugLog.log("addon ${d.name}: ${it.message}") }.getOrNull()
        }.sortedBy { it.name.lowercase() }
    }

    fun parse(json: String): Addon {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: throw BadAddon(BadAddon.Why.NOT_ADDON)
        val id = o.optString("id"); val version = o.optString("version")
        if (!Regex("[a-z0-9][a-z0-9-]{1,40}").matches(id) || o.optString("name").isBlank() || !Regex("\\d+(\\.\\d+){1,3}").matches(version)) throw BadAddon(BadAddon.Why.NOT_ADDON)
        val a = o.optJSONObject("android") ?: throw BadAddon(BadAddon.Why.WINDOWS_ONLY)
        if (a.optInt("sdk", 0) > SDK) throw BadAddon(BadAddon.Why.TOO_NEW)
        val list = a.optJSONArray("pages") ?: JSONArray()
        val pages = List(list.length()) { i ->
            val p = list.getJSONObject(i); val s = p.optJSONArray("scripts") ?: JSONArray()
            Page(p.optString("title").ifBlank { o.getString("name") }, p.optString("file"), List(s.length()) { s.getString(it) })
        }
        if (a.optInt("sdk", 0) < 1 || pages.isEmpty() || pages.any { p -> (p.scripts + p.file).any { !safe(it) } }) throw BadAddon(BadAddon.Why.NOT_ADDON)
        val u = o.optJSONObject("update")?.let { Source(it.optString("repo"), it.optString("asset"), it.optString("tagPrefix")) }
            ?.takeIf { Regex("[A-Za-z0-9-]{1,39}/[A-Za-z0-9._-]{1,100}").matches(it.repo) && Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,100}\\.zip").matches(it.asset) }
        return Addon(id, o.getString("name").trim(), version, o.optString("author"), o.optString("description"), pages, u)
    }

    /** A path that stays inside the add-on. */
    fun safe(p: String) = p.isNotEmpty() && p.split('/').none { it.isEmpty() || it == "." || it == ".." || ':' in it || '\\' in it }

    fun file(id: String, path: String): File? = if (!safe(path)) null else File(File(dir, id), path).takeIf { it.isFile }

    /** Unpacks beside the installed ones. Nothing runs or changes before [accept]. */
    suspend fun unpack(input: InputStream): Pair<Addon, File> = withContext(Dispatchers.IO) {
        val to = File(dir, ".new-${System.nanoTime()}").apply { mkdirs() }
        try {
            var total = 0L; var count = 0
            ZipInputStream(input.buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = e.name.replace('\\', '/')
                    if (++count > 3000) throw BadAddon(BadAddon.Why.TOO_BIG)
                    // What only Windows needs stays out.
                    val skip = name.endsWith("/") || name.endsWith(".dll", true) || !safe(name)
                    val out = if (skip) null else File(to, name).also { it.parentFile!!.mkdirs() }.outputStream()
                    val buf = ByteArray(32_768)
                    try {
                        while (true) { val n = z.read(buf); if (n < 0) break; total += n; if (total > MAX) throw BadAddon(BadAddon.Why.TOO_BIG); out?.write(buf, 0, n) }
                    } finally { out?.close() }
                }
            }
            // addon.json at the top or in the one folder of the zip.
            val root = if (File(to, "addon.json").isFile) to else to.listFiles().orEmpty().singleOrNull { it.isDirectory }?.takeIf { File(it, "addon.json").isFile } ?: throw BadAddon(BadAddon.Why.NOT_ADDON)
            val a = parse(File(root, "addon.json").readText())
            if (a.pages.any { p -> (p.scripts + p.file).any { !File(root, it).isFile } }) throw BadAddon(BadAddon.Why.NOT_ADDON)
            a to root
        } catch (e: Throwable) {
            to.deleteRecursively()
            throw if (e is java.util.zip.ZipException || e is IllegalArgumentException) BadAddon(BadAddon.Why.NOT_ADDON) else e
        }
    }

    fun refuse(root: File) { top(root).deleteRecursively() }
    private fun top(root: File) = if (root.parentFile == dir) root else root.parentFile!!

    @Synchronized
    fun accept(a: Addon, root: File) {
        val at = File(dir, a.id); val old = File(dir, ".old-${a.id}")
        old.deleteRecursively()
        if (at.exists() && !at.renameTo(old)) throw java.io.IOException("Could not replace the old version")
        if (!root.renameTo(at)) { old.renameTo(at); throw java.io.IOException("Could not install") }
        old.deleteRecursively()
        if (top(root) != root) top(root).deleteRecursively()
        _newer.value -= a.id
        read()
    }

    @Synchronized
    fun remove(id: String) {
        File(dir, id).deleteRecursively()
        prefs.edit().remove("set_$id").remove("secret_$id").apply()
        _newer.value -= id
        read()
    }

    // ---- what an add-on remembers ----

    fun settings(id: String): JSONObject = runCatching { JSONObject(prefs.getString("set_$id", "{}")!!) }.getOrDefault(JSONObject())
    fun secrets(id: String): JSONObject = prefs.getString("secret_$id", null)?.let(Vault::unlock)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    @Synchronized
    fun set(id: String, k: String, v: String) { prefs.edit().putString("set_$id", settings(id).put(k, v).toString()).apply() }

    @Synchronized
    fun setSecret(id: String, k: String, v: String?) {
        val o = secrets(id); if (v == null) o.remove(k) else o.put(k, v)
        prefs.edit().putString("secret_$id", Vault.lock(o.toString())).apply()
    }

    // ---- new versions, also from a private repository ----

    fun setKey(key: String) {
        prefs.edit().remove("checked").apply()
        if (key.isBlank()) prefs.edit().remove("githubKey").apply() else prefs.edit().putString("githubKey", Vault.lock(key.trim())).apply()
        _hasKey.value = key.isNotBlank()
    }

    fun find(releases: String, s: Source, installed: String): Newer? {
        val all = JSONArray(releases); var best: Newer? = null
        for (i in 0 until all.length()) {
            val r = all.getJSONObject(i)
            val tag = r.optString("tag_name")
            if (r.optBoolean("draft") || r.optBoolean("prerelease") || !tag.startsWith(s.prefix)) continue
            val v = tag.removePrefix(s.prefix).removePrefix("v")
            if (!Regex("\\d+(\\.\\d+){1,3}").matches(v) || !Updater.isNewer(v, best?.version ?: installed)) continue
            val files = r.optJSONArray("assets") ?: continue
            for (k in 0 until files.length()) {
                val f = files.getJSONObject(k)
                val api = f.optString("url"); val sha = f.optString("digest").removePrefix("sha256:").lowercase()
                if (f.optString("name") == s.asset && api.startsWith("https://api.github.com/repos/${s.repo}/releases/assets/", true) && sha.length == 64) best = Newer(v, api, sha)
            }
        }
        return best
    }

    private fun get(url: String, accept: String): HttpURLConnection {
        val key = prefs.getString("githubKey", null)?.let(Vault::unlock)
        var u = URL(url)
        repeat(5) {
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000; c.instanceFollowRedirects = false
            c.setRequestProperty("Accept", accept)
            // The key goes to GitHub itself, never to the storage it redirects to.
            if (key != null && u.host == "api.github.com") c.setRequestProperty("Authorization", "Bearer $key")
            val code = c.responseCode
            if (code !in 300..399) { if (code != 200) { c.disconnect(); throw java.io.IOException("GitHub: HTTP $code") }; return c }
            u = URL(u, c.getHeaderField("Location")); c.disconnect()
            if (u.protocol != "https") throw java.io.IOException("Not https")
        }
        throw java.io.IOException("Too many redirects")
    }

    /** Gives how many repositories could not be read. */
    suspend fun check(): Int = withContext(Dispatchers.IO) {
        val found = HashMap<String, Newer>(); var failed = 0
        for (a in _all.value) {
            val s = a.source ?: continue
            try {
                val c = get("https://api.github.com/repos/${s.repo}/releases?per_page=50", "application/vnd.github+json")
                find(c.inputStream.bufferedReader().use { it.readText() }, s, a.version)?.let { found[a.id] = it }
            } catch (e: Exception) { failed++; DebugLog.log("addon ${a.id}: ${e.message}") }
        }
        _newer.value = found
        failed
    }

    /** When the app opens, at most every 12 hours. Nothing is installed by itself, and a failure is tried again next time. */
    suspend fun checkIfDue(now: Long = System.currentTimeMillis()) {
        if (_all.value.none { it.source != null } || !Updater.autoCheckDue(prefs.getLong("checked", 0), now)) return
        if (check() == 0) prefs.edit().putLong("checked", now).apply()
    }

    suspend fun update(a: Addon) {
        val n = _newer.value[a.id] ?: return
        val bytes = withContext(Dispatchers.IO) { get(n.api, "application/octet-stream").inputStream.use { i -> val o = java.io.ByteArrayOutputStream(); val b = ByteArray(32_768); while (true) { val r = i.read(b); if (r < 0) break; o.write(b, 0, r); if (o.size() > MAX) throw BadAddon(BadAddon.Why.TOO_BIG) }; o.toByteArray() } }
        if (MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } != n.sha256) throw BadAddon(BadAddon.Why.CHANGED)
        val (fresh, root) = unpack(bytes.inputStream())
        if (fresh.id != a.id || fresh.version != n.version) { refuse(root); throw BadAddon(BadAddon.Why.CHANGED) }
        accept(fresh, root)
    }
}

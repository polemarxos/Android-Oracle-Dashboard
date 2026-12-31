package com.polemarxos.serverdashboard.web

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.webkit.JavaScriptReplyProxy
import com.polemarxos.serverdashboard.Side
import com.polemarxos.serverdashboard.addon.Addon
import com.polemarxos.serverdashboard.addon.Addons
import com.polemarxos.serverdashboard.addon.Page
import com.polemarxos.serverdashboard.core.Server
import com.polemarxos.serverdashboard.core.Services
import com.polemarxos.serverdashboard.data.DebugLog
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Base64

/** The files of the phone, chosen by the user each time. */
interface Files {
    suspend fun open(): Uri?
    suspend fun create(name: String): Uri?
}

/** Answers what an add-on page asks for (assets/addon/dash.js). It never sees the key or password of the server. */
class AddonHost(private val context: Context, private val server: Server, private val addon: Addon, private val files: Files) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    fun state(connected: Boolean): JSONObject = JSONObject().put("connected", connected)
        .put("server", JSONObject().put("name", server.name).put("host", server.host).put("port", server.port).put("user", server.user))

    fun start(connected: Boolean): JSONObject = state(connected).put("addon", JSONObject().put("id", addon.id).put("version", addon.version))
        .put("settings", Addons.settings(addon.id)).put("secrets", Addons.secrets(addon.id)).put("language", context.resources.configuration.locales[0].language)

    fun close() = scope.cancel()

    /** Something was saved: a page that reloads itself must find it. */
    var saved: () -> Unit = {}
    private var page: JavaScriptReplyProxy? = null

    fun tell(connected: Boolean) { runCatching { page?.postMessage(state(connected).put("ev", "state").toString()) } }

    fun handle(text: String, reply: JavaScriptReplyProxy) { page = reply; if (text != "{\"op\":\"hello\"}") answerTo(text, reply) }

    private fun answerTo(text: String, reply: JavaScriptReplyProxy) = handle(text) { o -> main.post { runCatching { reply.postMessage(o) } } }

    /** The answers of one call arrive in the order they were given: a command's last output before its end. */
    fun handle(text: String, say: (String) -> Unit) {
        val m = runCatching { JSONObject(text) }.getOrNull() ?: return
        val id = m.optLong("id")
        fun tell(ev: String, f: JSONObject.() -> Unit = {}) = say(JSONObject().put("id", id).put("ev", ev).apply(f).toString())
        scope.launch {
            try {
                val r = answer(m) { ev, f -> tell(ev, f) }
                tell("done") { put("r", r ?: JSONObject.NULL) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                DebugLog.log("addon ${addon.id} ${m.optString("op")}: ${e.javaClass.simpleName}: ${e.message}")
                tell("fail") { put("error", e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private fun b64(b: ByteArray, n: Int = b.size) = Base64.getEncoder().encodeToString(if (n == b.size) b else b.copyOf(n))
    private fun JSONObject.data(k: String) = if (isNull(k)) null else Base64.getDecoder().decode(getString(k))

    private suspend fun answer(m: JSONObject, tell: (String, JSONObject.() -> Unit) -> Unit): Any? = when (m.getString("op")) {
        "run" -> {
            val out = ByteArrayOutputStream(); val err = ByteArrayOutputStream()
            fun keep(to: ByteArrayOutputStream, ev: String) = { b: ByteArray, n: Int -> if (to.size() < 20_000_000) to.write(b, 0, n); tell(ev) { put("d", b64(b, n)) } }
            val code = Side.ssh(server.id).exec(m.getString("cmd"), m.optLong("timeout", 120).coerceIn(1, 7200) * 1000, (m.data("stdin") ?: ByteArray(0)).inputStream(), keep(out, "out"), keep(err, "err"))
            JSONObject().put("code", code).put("out", b64(out.toByteArray())).put("err", b64(err.toByteArray()))
        }
        "http" -> http(m)
        "tcp" -> Socket().use { s ->
            s.connect(InetSocketAddress(m.getString("host"), m.getInt("port")), 8_000); s.soTimeout = 8_000
            s.getOutputStream().run { write(m.data("data")!!); flush() }
            val b = ByteArray(m.optInt("count", 1).coerceIn(1, 65_536)); var n = 0
            while (n < b.size) { val r = s.getInputStream().read(b, n, b.size - n); if (r < 0) break; n += r }
            JSONObject().put("data", b64(b, n))
        }
        "open" -> files.open()?.let { u -> JSONObject().put("name", name(u)).put("b64", b64(context.contentResolver.openInputStream(u)!!.use { limited(it, 50_000_000) })) }
        "save" -> files.create(m.getString("name").substringAfterLast('/'))?.let { u -> context.contentResolver.openOutputStream(u, "wt")!!.use { it.write(m.data("data")!!) }; true } ?: false
        "download" -> files.create(m.getString("name").substringAfterLast('/'))?.let { u -> download(m.getString("remote"), u, tell) }
        "upload" -> files.open()?.let { u -> upload(u, m.getString("remote"), tell) }
        "set" -> { Addons.set(addon.id, m.getString("k"), m.getString("v")); main.post { saved() }; true }
        "secret" -> { Addons.setSecret(addon.id, m.getString("k"), if (m.isNull("v")) null else m.getString("v")); main.post { saved() }; true }
        else -> throw IllegalArgumentException("Unknown call")
    }

    private fun limited(i: InputStream, max: Int): ByteArray {
        val o = ByteArrayOutputStream(); val b = ByteArray(32_768)
        while (true) { val n = i.read(b); if (n < 0) return o.toByteArray(); o.write(b, 0, n); if (o.size() > max) throw java.io.IOException("The file is too big") }
    }

    private fun name(u: Uri) = runCatching { context.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: "file"

    private fun http(m: JSONObject): JSONObject {
        val method = m.getString("method").uppercase()
        val url = URL(m.getString("url"))
        require(url.protocol == "https") { "Only https" }
        val c = url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 30_000; c.useCaches = false
            try { c.requestMethod = method } catch (e: java.net.ProtocolException) {
                // Android's client knows PATCH, plain Java does not.
                c.requestMethod = "POST"; c.setRequestProperty("X-HTTP-Method-Override", method)
            }
            m.optJSONObject("headers")?.let { h -> h.keys().forEach { c.setRequestProperty(it, h.getString(it)) } }
            if (!m.isNull("body")) { c.doOutput = true; c.outputStream.use { it.write(m.getString("body").toByteArray()) } }
            val status = c.responseCode
            val body = (if (status >= 400) c.errorStream else c.inputStream)?.use { limited(it, 50_000_000) } ?: ByteArray(0)
            return JSONObject().put("status", status).put("body", b64(body))
        } finally { c.disconnect() }
    }

    private suspend fun download(remote: String, to: Uri, tell: (String, JSONObject.() -> Unit) -> Unit): JSONObject {
        val ssh = Side.ssh(server.id); val q = Services.quote(remote)
        val total = ssh.run("stat -L -c %s -- $q 2>/dev/null").text.trim().toLongOrNull() ?: -1
        var done = 0L; var last = 0L; val err = ByteArrayOutputStream()
        try {
            val code = withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(to, "wt")!! }.use { o ->
                ssh.exec("cat -- $q", 7_200_000, null, { b, n ->
                    o.write(b, 0, n); done += n
                    val t = System.nanoTime(); if (t - last > 400_000_000) { last = t; val d = done; tell("progress") { put("done", d).put("total", total) } }
                }, { b, n -> err.write(b, 0, n) })
            }
            if (code != 0) throw java.io.IOException(err.toString("UTF-8").trim().ifEmpty { "exit $code" })
            if (total >= 0 && done != total) throw java.io.IOException("Only $done of $total bytes arrived")
            return JSONObject().put("size", done)
        } catch (e: Throwable) { runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, to) }; throw e }
    }

    private suspend fun upload(from: Uri, remote: String, tell: (String, JSONObject.() -> Unit) -> Unit): JSONObject {
        val total = runCatching { context.contentResolver.openAssetFileDescriptor(from, "r")?.use { it.length } }.getOrNull() ?: -1
        var done = 0L; var last = 0L
        val source = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(from)!! }
        val counted = object : java.io.FilterInputStream(source) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { n ->
                if (n > 0) { done += n; val t = System.nanoTime(); if (t - last > 400_000_000) { last = t; val d = done; tell("progress") { put("done", d).put("total", total) } } }
            }
        }
        val err = ByteArrayOutputStream(); val out = ByteArrayOutputStream(); val q = Services.quote(remote)
        val code = counted.use { Side.ssh(server.id).exec("umask 077; cat > $q && stat -L -c %s -- $q", 7_200_000, it, { b, n -> out.write(b, 0, n) }, { b, n -> err.write(b, 0, n) }) }
        if (code != 0) throw java.io.IOException(err.toString("UTF-8").trim().ifEmpty { "exit $code" })
        if (out.toString("UTF-8").trim() != done.toString()) throw java.io.IOException("The file did not arrive whole")
        return JSONObject().put("name", name(from)).put("size", done)
    }

    companion object {
        fun origin(a: Addon, p: Page) = "https://" + a.id + "-" + a.pages.indexOf(p) + ".addon.example"

        /** Runs before the page: the state, the calls (dash.js), then the add-on's own scripts. */
        fun scripts(context: Context, a: Addon, p: Page, start: JSONObject): String =
            "if (window === window.top) {\nwindow.__dashInit = " + start.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029") + ";\n" +
                context.assets.open("addon/dash.js").bufferedReader().use { it.readText() } + "\n" +
                p.scripts.joinToString("\n") { Addons.file(a.id, it)!!.readText() } + "\n}"
    }
}

package com.polemarxos.serverdashboard

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.polemarxos.serverdashboard.core.*
import com.polemarxos.serverdashboard.data.Store
import com.polemarxos.serverdashboard.data.Vault
import com.polemarxos.serverdashboard.net.*
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import javax.crypto.spec.SecretKeySpec

/** Against a real SSH server, with the classes that Android really uses. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServerTests {
    private lateinit var fake: FakeServer
    private val c: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun up() {
        assumeTrue(FakeServer.possible)
        fake = FakeServer()
        Vault.key = { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
        c.getSharedPreferences("dashboard", 0).edit().clear().commit()
        Store.init(c); Hub.init(c); Hub.forget("s1"); com.polemarxos.serverdashboard.addon.Addons.init(c)
        Hub.pause = 250; Hub.retryPause = 200; Hub.onlineProbe = { true }
        shadowOf(c as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun down() { Side.close(); if (::fake.isInitialized) { fake.stop(); fake.dir.deleteRecursively() } }

    private fun hostKey(): String = runBlocking {
        try { Ssh(fake.server(), fake.secret()).use { it.open() }; error("trusted a stranger") } catch (e: NewHostKey) { e.hostKey }
    }

    private fun failure(s: Server, k: Secret): Fail = runBlocking { try { Ssh(s, k).use { it.open() }; error("worked") } catch (e: SshError) { e.why } }

    @Test fun login() = runBlocking {
        val hk = hostKey()
        val shown = ProcessBuilder("ssh-keygen", "-lf", "${fake.dir}/host.pub").start().inputStream.bufferedReader().readText()
        assertTrue("$hk / $shown", hk.startsWith("ssh-ed25519 ") && "SHA256:" + hk.substringAfter(' ') in shown)
        val s = fake.server(hk)
        for ((k, p) in listOf("ed" to "", "ec" to "", "oracle" to "", "locked" to "open sesame")) {
            Ssh(s, fake.secret(k, p)).use { assertEquals("$k", "hi", it.run("echo hi").text.trim()) }
        }
        assertEquals(false, Ssh.wantsPassphrase(fake.key("oracle"))); assertEquals(true, Ssh.wantsPassphrase(fake.key("locked"))); assertNull(Ssh.wantsPassphrase(fake.key("ed.pub")))
        assertEquals(Fail.LOGIN, failure(s, fake.secret("other")))
        assertEquals(Fail.KEY_FILE, failure(s, fake.secret("locked", "wrong")))
        assertEquals(Fail.HOST_KEY, failure(fake.server("ssh-ed25519 AAAA"), fake.secret()))
        // Accepted with another kind of key: still the same server.
        val rsa = ProcessBuilder("ssh-keygen", "-lf", "${fake.dir}/hostrsa.pub").start().inputStream.bufferedReader().readText().substringAfter("SHA256:").substringBefore(' ')
        Ssh(fake.server("ssh-rsa $rsa"), fake.secret()).use { it.open() }
        Ssh(s, fake.secret()).use { x ->
            assertEquals(3, x.run("echo no >&2; exit 3").code)
            val long = x.run("seq 1 60000").text; assertTrue(long.endsWith("60000\n"))
            val both = listOf(async { x.run("sleep 0.5; echo a").text }, async { x.run("echo b").text }).awaitAll(); assertEquals(listOf("a\n", "b\n"), both)
            try { x.run("sleep 30", 500); fail() } catch (e: SshError) { assertEquals(Fail.SILENT, e.why) }
            assertEquals("again\n", x.run("echo again").text)
        }
        fake.stop()
        assertEquals(Fail.REFUSED, failure(s, fake.secret()))
        assertEquals(Fail.NAME, failure(s.copy(host = "no-such-name.invalid"), fake.secret()))
    }

    private fun add(s: Server) { Store.save(s, fake.secret()) }
    private fun news(): List<String> = Store.events.value.map { (if (it.problem) "!" else "") + it.key }.also { Store.clearEvents() }
    private fun shown() = c.getSystemService(NotificationManager::class.java).activeNotifications.map { it.notification.extras.getString("android.title") }

    @Test fun background() = runBlocking {
        val hk = hostKey()
        assertFalse("off until the user wants them", Store.settings.value.alerts); Store.update { it.copy(alerts = true) }
        add(fake.server(hk).copy(watched = setOf("web.service", "db.service"), cpuLimit = 100, ramLimit = 100, diskLimit = 100))
        Hub.checkAll()
        assertEquals(emptyList<String>(), news())
        val snap = Hub.live.value["s1"]!!.snap!!
        assertTrue(snap.memTotal > 1e8 && snap.cores > 0 && snap.uptime > 0 && snap.disks.isNotEmpty() && snap.os.isNotEmpty() && snap.bootId.length > 30)
        assertNotNull(Hub.live.value["s1"]!!.rates); assertTrue(Store.checked.value["s1"]!! > 0)

        fake.unit("web", "inactive dead 0"); fake.unit("old", "failed failed 0")
        Hub.checkAll()
        assertEquals(setOf("!DOWN:web.service", "!FAILED:old.service"), news().toSet())
        assertTrue(shown().toString(), "Oracle: web is not running" in shown() && "Oracle: old failed" in shown())
        Hub.checkAll(); assertEquals(emptyList<String>(), news()) // told once
        // Also when Android ended the app in between.
        Hub.forget("s1"); Store.init(c); Hub.init(c)
        Hub.checkAll(); assertEquals(emptyList<String>(), news())
        fake.unit("web", "active running 0"); fake.unit("old", "inactive dead 0")
        Hub.checkAll()
        assertEquals(setOf("DOWN:web.service", "FAILED:old.service"), news().toSet())
        assertTrue(shown().toString(), "Oracle: web is running again" in shown() && "Oracle: web is not running" !in shown())

        fake.unit("db", "active running 2"); Hub.checkAll(); assertEquals(listOf("!RESTARTED:db.service"), news())
        fake.unit("db", "active running 3"); Hub.checkAll(); assertEquals(emptyList<String>(), news()) // not again within the hour

        fake.stop()
        Hub.onlineProbe = { false }; Hub.checkAll(); assertEquals(emptyList<String>(), news())
        assertEquals(Fail.PHONE_OFFLINE, Hub.live.value["s1"]!!.fail)
        Hub.onlineProbe = { true }; Hub.checkAll(); assertEquals(listOf("!OFFLINE"), news())
        fake.start(); Hub.checkAll(); assertEquals(listOf("OFFLINE"), news())
        fake.stop(); fake.start("host2"); Hub.checkAll(); assertEquals(listOf("!HOST_KEY"), news())
        fake.stop(); fake.start(); Hub.checkAll(); assertEquals(listOf("HOST_KEY"), news())
    }

    @Test fun terminal() = runBlocking {
        add(fake.server(hostKey()))
        var got = ""
        val sink: (ByteArray) -> Unit = { synchronized(this@ServerTests) { got += String(it) } }
        suspend fun until(f: () -> Boolean) = withTimeoutOrNull(8_000) { while (!f()) delay(20) } ?: fail("$got ${Terminal.now.value}")
        Terminal.attach(sink); Terminal.open("s1", 77, 21)
        until { Terminal.now.value.state == Terminal.State.OPEN }
        Terminal.type("stty size; tty; echo \$TERM Αθ\n".toByteArray())
        until { "21 77" in got && "/dev/pts" in got && "xterm-256color Αθ" in got }
        Terminal.resize(100, 30); Terminal.type("stty size\n".toByteArray()); until { "30 100" in got }
        // A new screen gets what was there.
        Terminal.detach(sink); assertTrue("30 100" in String(Terminal.attach(sink)))
        // Add-ons on the same connection do not disturb it, not even a command that takes too long.
        val out = java.io.ByteArrayOutputStream(); val err = java.io.ByteArrayOutputStream()
        assertEquals(4, Side.ssh("s1").exec("cat; echo bad >&2; exit 4", 5_000, ByteArray(300_000) { 65 }.inputStream(), { b, n -> out.write(b, 0, n) }, { b, n -> err.write(b, 0, n) }))
        assertEquals(300_000, out.size()); assertEquals("bad\n", err.toString())
        try { Side.ssh("s1").run("sleep 30", 300); fail() } catch (e: SshError) { }
        Terminal.type("echo still here\n".toByteArray()); until { "still here\r\n" in got.substringAfter("echo still here") }
        Side.left(100); Side.back(); delay(300); assertEquals(Terminal.State.OPEN, Terminal.now.value.state)
        Side.left(100); until { Terminal.now.value.state == Terminal.State.ENDED }
        got = ""; Terminal.open("s1", 80, 24); until { Terminal.now.value.state == Terminal.State.OPEN }
        Side.leave(alerts = false, picking = true); Side.back(); Side.leave(alerts = true, picking = false); delay(200); assertEquals(Terminal.State.OPEN, Terminal.now.value.state)
        Side.leave(alerts = false, picking = false); assertEquals("closed at once", Terminal.State.ENDED, Terminal.now.value.state)
        Terminal.open("s1", 80, 24); until { Terminal.now.value.state == Terminal.State.OPEN }
        Terminal.type("exit\n".toByteArray()); until { Terminal.now.value.state == Terminal.State.ENDED }; assertNull(Terminal.now.value.fail)
        fake.stop(); Side.close(); Terminal.open("s1", 80, 24); until { Terminal.now.value.fail == Fail.REFUSED }
    }

    private suspend fun ask(h: com.polemarxos.serverdashboard.web.AddonHost, call: org.json.JSONObject): List<org.json.JSONObject> {
        val all = java.util.concurrent.CopyOnWriteArrayList<org.json.JSONObject>()
        h.handle(call.put("id", 5).toString()) { all += org.json.JSONObject(it) }
        withTimeout(10_000) { while (all.none { it.getString("ev") in setOf("done", "fail") }) delay(20) }
        return all
    }

    @Test fun addonCalls() = runBlocking {
        val s = fake.server(hostKey()); add(s)
        val a = com.polemarxos.serverdashboard.addon.Addon("x-y", "X", "1.0.0", "", "", listOf(com.polemarxos.serverdashboard.addon.Page("P", "i.html", emptyList())), null)
        val local = java.io.File(fake.dir, "local.bin").apply { writeBytes(ByteArray(700_000) { (it * 7).toByte() }) }
        val saved = java.io.File(fake.dir, "saved.bin")
        val files = object : com.polemarxos.serverdashboard.web.Files {
            override suspend fun open() = android.net.Uri.fromFile(local)
            override suspend fun create(name: String) = android.net.Uri.fromFile(saved)
        }
        val h = com.polemarxos.serverdashboard.web.AddonHost(c, s, a, files)
        fun call(op: String) = org.json.JSONObject().put("op", op)
        fun plain(o: org.json.JSONObject, k: String) = String(java.util.Base64.getDecoder().decode(o.getString(k)))
        val r = ask(h, call("run").put("cmd", "cat; echo e >&2; exit 2").put("stdin", "aGk="))
        r.last().getJSONObject("r").let { assertEquals(2, it.getInt("code")); assertEquals("hi", plain(it, "out")); assertEquals("e\n", plain(it, "err")) }
        assertTrue(r.any { it.getString("ev") == "out" }); assertEquals("done", r.last().getString("ev"))
        val at = "${fake.dir}/it's here.bin"
        assertEquals(700_000, ask(h, call("upload").put("remote", at)).last().getJSONObject("r").getInt("size"))
        assertArrayEquals(local.readBytes(), java.io.File(at).readBytes())
        assertEquals(700_000, ask(h, call("download").put("remote", at).put("name", "a/b.bin")).last().getJSONObject("r").getInt("size"))
        assertArrayEquals(local.readBytes(), saved.readBytes())
        assertEquals("fail", ask(h, call("download").put("remote", "/no/such").put("name", "b")).last().getString("ev"))
        assertEquals("fail", ask(h, call("http").put("method", "GET").put("url", "http://127.0.0.1/")).last().getString("ev"))
        assertEquals("fail", ask(h, call("nonsense")).last().getString("ev"))
        ask(h, call("secret").put("k", "t").put("v", "topsecret")); ask(h, call("set").put("k", "a").put("v", "b"))
        h.start(true).let { assertEquals("topsecret", it.getJSONObject("secrets").getString("t")); assertEquals("b", it.getJSONObject("settings").getString("a")); assertFalse("PRIVATE" in it.toString()) }
        assertFalse("topsecret" in c.getSharedPreferences("addons", 0).all.toString())
        h.close()
    }

    @Test fun longOutputs() = runBlocking {
        Ssh(fake.server(hostKey()), fake.secret()).use { x -> for (n in listOf(100_000, 700_000, 5_000_000, 30_000_000)) for (inp in listOf(false, true)) {
            var t = 0L; val big = java.io.File(fake.dir, "big").apply { writeBytes(ByteArray(n) { (it * 7).toByte() }) }
            assertEquals(0, x.exec("cat ${big.path}", 5_000, if (inp) ByteArray(0).inputStream() else null, { _, k -> t += k })); assertEquals(n.toLong(), t)
        } }
    }

    @Test fun switchedOff() = runBlocking {
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(c)
        fun scheduled() = androidx.work.WorkManager.getInstance(c).getWorkInfosForUniqueWork("check").get().count { !it.state.isFinished }
        add(fake.server(hostKey()).copy(watched = setOf("web.service"), cpuLimit = 100, ramLimit = 100, diskLimit = 100))
        com.polemarxos.serverdashboard.work.Check.schedule(c); assertEquals(0, scheduled())
        Store.update { it.copy(alerts = true) }; com.polemarxos.serverdashboard.work.Check.schedule(c); assertEquals(1, scheduled())
        Store.update { it.copy(alerts = false) }; com.polemarxos.serverdashboard.work.Check.schedule(c); assertEquals(0, scheduled())
        // The open app still finds and lists the problem, without a notification.
        fake.unit("web", "inactive dead 0"); Hub.checkAll()
        assertEquals(listOf("!DOWN:web.service"), news()); assertEquals(emptyList<String>(), shown())
    }

    @Test fun commandsAndOpenApp() = runBlocking {
        add(fake.server(hostKey()).copy(watched = setOf("web.service"), cpuLimit = 100, ramLimit = 100, diskLimit = 100))
        Hub.wantUnits = true
        val w = launch(Dispatchers.Default) { Hub.watch("s1") }
        suspend fun until(what: String, f: () -> Boolean) = withTimeoutOrNull(8_000) { while (!f()) delay(30) } ?: fail("$what: " + Hub.live.value)
        until("units") { Hub.live.value["s1"]?.units?.size == 3 && Hub.live.value["s1"]?.rates != null }
        assertNull(Hub.act("s1", Services.Verb.STOP, "web.service"))
        assertEquals("inactive dead 0", fake.unitState("web"))
        until("stopped") { Hub.live.value["s1"]!!.snap!!.watch["web.service"]!!.active == "inactive" }
        delay(1_000); assertEquals("stopping it yourself is no news", emptyList<String>(), news())
        assertEquals(1, Hub.live.value["s1"]!!.active.size)
        assertNull(Hub.act("s1", Services.Verb.START, "web.service")); until("ok") { Hub.live.value["s1"]!!.active.isEmpty() }
        assertEquals(listOf("DOWN:web.service"), news())
        assertTrue("log of web.service" in Hub.logs("s1", "web.service"))
        fake.noSudo(true); assertTrue("password is required" in Hub.act("s1", Services.Verb.RESTART, "db.service")!!); assertEquals(emptySet<String>(), Hub.live.value["s1"]!!.busy)
        fake.noSudo(false)
        fake.stop(); until("away") { Hub.live.value["s1"]!!.active.any { it.kind == Kind.OFFLINE } }
        fake.start(); until("back") { Hub.live.value["s1"]!!.connected && Hub.live.value["s1"]!!.active.isEmpty() }
        w.cancelAndJoin(); Hub.wantUnits = false
        val saved = java.io.File(c.applicationInfo.dataDir, "shared_prefs/dashboard.xml").takeIf { it.exists() }?.readText().orEmpty()
        assertFalse("PRIVATE KEY" in saved)
        Store.remove("s1"); assertNull(Store.secret("s1")); assertEquals("", Store.selected.value)
    }
}

package com.polemarxos.serverdashboard

import com.polemarxos.serverdashboard.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoreTests {
    private val s = Server("a", "A", "h", watched = setOf("w.service"))
    private val calm = Snapshot(memTotal = 100, memFree = 60, bootId = "b1", disks = listOf(Disk("/", "sda", 100, 50, 50)), watch = mapOf("w.service" to Watch("active", "running", 0)))
    private val low = Rates(10.0, 0.0, 0.0)

    private fun play(vararg steps: Pair<Snapshot, Rates?>, m0: Memory = Memory(), srv: Server = s): Pair<Memory, List<String>> {
        var m = m0; val out = mutableListOf<String>()
        steps.forEachIndexed { i, (x, r) -> Alerts.ok(srv, m, x, r, i * 1000L).let { (n, e) -> m = n; e.forEach { out += "$i" + (if (it.problem) "!" else "") + it.key } } }
        return m to out
    }

    @Test fun limits() {
        val hot = Rates(95.0, 0.0, 0.0)
        assertEquals(listOf("2!CPU", "5CPU"), play(calm to hot, calm to hot, calm to hot, calm to hot, calm to Rates(87.0, 0.0, 0.0), calm to low).second)
        assertEquals(emptyList<String>(), play(calm to hot, calm to hot, calm to low, calm to hot, calm to hot, calm to low).second)
        val full = calm.copy(memFree = 5, disks = listOf(Disk("/", "sda", 100, 95, 5)))
        assertEquals(listOf("0!DISK:/", "1!RAM", "2RAM", "2DISK:/"), play(full to low, full to low, calm to low).second)
    }

    @Test fun servicesAndReboot() {
        val down = calm.copy(watch = mapOf("w.service" to Watch("failed", "failed", 0)), failed = listOf("w.service", "x.service"))
        assertEquals(listOf("0!FAILED:x.service", "1!DOWN:w.service", "2FAILED:x.service", "2DOWN:w.service"), play(down to low, down to low, calm to low).second)
        assertEquals("one restart is no fall", emptyList<String>(), play(calm to low, calm.copy(watch = mapOf("w.service" to Watch("activating", "start", 0))) to low, calm to low).second)
        val m = play(calm to low).first
        assertEquals(listOf("0!REBOOT"), play(calm.copy(bootId = "b2", watch = mapOf("w.service" to Watch("active", "running", 4))) to low, m0 = m).second)
        // Switched off by the user: gone without a word.
        val m2 = play(down to low, down to low).first
        val (m3, words) = play(down to low, m0 = m2, srv = s.copy(watched = emptySet(), alertFailed = false))
        assertEquals(emptyList<String>(), words); assertTrue(m3.active.isEmpty())
        // Nothing known about the service: nothing claimed.
        assertEquals(emptyList<String>(), play(calm to low, calm.copy(watch = emptyMap()) to low, calm.copy(watch = emptyMap()) to low).second)
    }

    @Test fun offlineAndMemory() {
        var (m, e) = Alerts.failed(s, Memory(), Fail.SILENT, 1); assertTrue(e.isEmpty() && m.unsure)
        assertFalse(m.kept().unsure)
        Alerts.failed(s, m, Fail.REFUSED, 2).let { m = it.first; e = it.second }; assertEquals(Kind.OFFLINE, e.single().kind); assertFalse(m.unsure)
        assertEquals(m.kept(), Memory.of(JSONObject(m.json().toString())))
        assertEquals(listOf(false to Kind.OFFLINE, true to Kind.LOGIN), Alerts.failed(s, m, Fail.LOGIN, 3).second.map { it.problem to it.kind })
        assertTrue(Alerts.failed(s, Memory(), Fail.PHONE_OFFLINE, 1).second.isEmpty())
        val f = s.copy(cpuLimit = 70, hostKey = "x y"); assertEquals(f, Server.of(JSONObject(f.json().toString())))
    }

    @Test fun textAndCommands() {
        assertEquals(Triple("opc", "203.0.113.5", 2222), Fmt.address(" opc@203.0.113.5:2222 ")); assertEquals(Triple(null, "my.server.gr", null), Fmt.address("my.server.gr"))
        assertEquals(Triple(null, "2001:db8::1", null), Fmt.address("2001:db8::1")); assertEquals(Triple(null, "2001:db8::1", 22), Fmt.address("[2001:db8::1]:22"))
        for (bad in listOf("", "a b", "h:x", "h:70000", "-oProxy", "a;b")) assertNull(bad, Fmt.address(bad))
        assertEquals("1,5 GB", Fmt.bytes(1_610_612_736, Locale.forLanguageTag("el"))); assertEquals("8.0 Mbps", Fmt.speed(1e6, Locale.US))
        for (bad in listOf("a b.service", "a';reboot;'.service", "a.timer", "\$(x).service")) assertThrows(IllegalArgumentException::class.java) { Services.command(Services.Verb.STOP, bad) }
        assertTrue(Services.valid("getty@tty1.service")); assertFalse("reboot" in Metrics.script(listOf("a';reboot;'.service")))
        assertThrows(Metrics.Incomplete::class.java) { Metrics.parse("##STAT\ncpu 1 2") }
        val u = Services.parse("● a.service loaded failed failed My text here\n  b@1.service loaded active running B\nnoise\n"); assertEquals(listOf("a.service", "b@1.service"), u.map { it.name }); assertTrue(u[0].failed)
    }

    @Test fun logHidesAddresses() {
        com.polemarxos.serverdashboard.data.DebugLog.hosts = listOf("my.server.gr")
        val t = com.polemarxos.serverdashboard.data.DebugLog.clean("to my.server.gr/203.0.113.7:22 or 2001:db8:0:1::5"); assertFalse(t, "server.gr" in t || "203.0" in t || "db8" in t)
    }

    /** Both languages have the same texts with the same places for values. */
    @Test fun words() {
        fun read(d: String) = Regex("<string name=\"(\\w+)\"([^>]*)>(.*?)</string>").findAll(java.io.File("src/main/res/$d/strings.xml").readText()).filter { "translatable" !in it.groupValues[2] }.associate { it.groupValues[1] to it.groupValues[3] }
        val en = read("values"); val el = read("values-el"); assertEquals(en.keys, el.keys)
        for ((k, v) in en) assertEquals(k, Regex("%\\d\\$\\w").findAll(v).map { it.value }.toSet(), Regex("%\\d\\$\\w").findAll(el[k]!!).map { it.value }.toSet())
    }

    private fun zip(vararg f: Pair<String, String>) = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> f.forEach { (n, t) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray().inputStream()

    @Test fun addons() = kotlinx.coroutines.runBlocking {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>(); val dir = java.io.File(c.filesDir, "addons")
        val A = com.polemarxos.serverdashboard.addon.Addons; A.init(c)
        fun json(v: String, android: String = ""","android":{"sdk":1,"pages":[{"title":"T","file":"web/i.html","scripts":["web/a.js"]}]}""") =
            """{"id":"my-addon","name":"Mine","version":"$v","entry":"X.dll","sdk":1$android,"update":{"repo":"o/r","asset":"M.zip","tagPrefix":"m-"}}"""
        val (a, root) = A.unpack(zip("addon.json" to json("1.0.0"), "web/i.html" to "one", "web/a.js" to "x", "X.dll" to "MZ", "../../evil.txt" to "no"))
        assertTrue(A.all.value.isEmpty()); A.accept(a, root)
        assertEquals("one", A.file("my-addon", "web/i.html")!!.readText()); assertNull(A.file("my-addon", "../my-addon/web/i.html")); assertNull(A.file("my-addon", "X.dll")); assertFalse(java.io.File(c.filesDir, "evil.txt").exists())
        // The same in a folder of the zip, over the old one.
        A.unpack(zip("M/addon.json" to json("1.1.0"), "M/web/i.html" to "two", "M/web/a.js" to "x")).let { (n, r) -> A.accept(n, r) }
        assertEquals("two", A.file("my-addon", "web/i.html")!!.readText()); assertEquals("1.1.0", A.all.value.single().version); assertEquals(listOf("my-addon"), dir.list()!!.toList())
        suspend fun why(vararg f: Pair<String, String>) = try { A.unpack(zip(*f)); null } catch (e: com.polemarxos.serverdashboard.addon.BadAddon) { e.why.name }
        assertEquals("WINDOWS_ONLY", why("addon.json" to json("1.0.0", ""))); assertEquals("NOT_ADDON", why("a.txt" to "x")); assertEquals("NOT_ADDON", why("addon.json" to json("1.0.0")))
        assertEquals("TOO_NEW", why("addon.json" to json("1.0.0").replace("{\"sdk\":1,\"pages", "{\"sdk\":2,\"pages"))); assertEquals("NOT_ADDON", why("addon.json" to json("1.0.0").replace("web/a.js", "../a.js")))
        assertEquals(1, dir.list()!!.size)
        fun rel(tag: String, repo: String = "o/r", more: String = "") = """{"tag_name":"$tag"$more,"assets":[{"name":"M.zip","url":"https://api.github.com/repos/$repo/releases/assets/1","digest":"sha256:${"a".repeat(64)}"}]}"""
        val s = a.source!!
        assertEquals("1.10.0", A.find("[${rel("m-1.9.0")},${rel("m-1.10.0")},${rel("other-3.0.0")},${rel("m-2.0.0", more = ",\"draft\":true")},${rel("m-3.0.0", "evil/r")}]", s, "1.1.0")!!.version)
        assertNull(A.find("[${rel("m-1.1.0")}]", s, "1.1.0"))
        A.remove("my-addon"); assertTrue(dir.list()!!.isEmpty())
    }
}

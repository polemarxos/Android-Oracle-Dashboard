package com.polemarxos.serverdashboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import com.polemarxos.serverdashboard.core.*
import com.polemarxos.serverdashboard.data.ThemeMode
import com.polemarxos.serverdashboard.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.sin

/** Made-up server for the pictures. */
object Demo {
    val now: Long = Calendar.getInstance().apply { set(2026, 11, 31, 9, 41, 0) }.timeInMillis
    private const val G = 1_073_741_824L
    val server = Server("a", "Oracle", "203.0.113.10", hostKey = "ssh-ed25519 x", keyName = "ssh-key.key", watched = setOf("nginx.service", "postgresql.service", "my-app.service"))
    private fun u(n: String, a: String, s: String, t: String) = Unit_("$n.service", "loaded", a, s, t)
    val units = listOf(
        u("cron", "active", "running", "Regular background program processing daemon"), u("my-app", "active", "running", "My application"), u("nginx", "active", "running", "A high performance web server and a reverse proxy server"),
        u("backup", "inactive", "dead", "Nightly backup"), u("postgresql", "active", "running", "PostgreSQL database"), u("ssh", "active", "running", "OpenBSD Secure Shell server"), u("systemd-journald", "active", "running", "Journal Service"),
    )
    private val run = Watch("active", "running", 0)
    val snap = Snapshot(1, 1, 4, 24 * G, 14 * G + G / 5, 0, 0, 2_002_000.0, listOf(0.42, 0.31, 0.28),
        listOf(Disk("/", "sda1", 96 * G, 35 * G, 61 * G), Disk("/data", "sdb", 100 * G, 64 * G, 36 * G)), 0, 0, "my-server", "6.8.0-oracle", "Ubuntu 24.04.4 LTS", "b", emptyList(), server.watched.associateWith { run })
    private val trace = List(60) { Point((14 + 8 * sin(it * 0.9) + (if (it % 17 == 9) 45 else 0) + (if (it % 17 == 10) 20 else 0) + it % 5).toFloat(), 40f) }
    val live = Live(true, null, snap, Rates(18.4, 412_000.0, 96_000.0), trace, now, units)
    private fun e(k: Kind, p: Boolean, min: Int, arg: String = "", v: Int = 0, l: Int = 0) = Event("a", "Oracle", now - min * 60_000L, k, p, arg, v, l)
    val broken = listOf(e(Kind.DOWN, true, 4, "my-app.service"), e(Kind.DISK, true, 40, "/data", 92, 90))
    val events = broken + listOf(e(Kind.OFFLINE, false, 1500), e(Kind.OFFLINE, true, 1530), e(Kind.REBOOT, true, 1500, v = 3), e(Kind.RESTARTED, true, 4000, "nginx.service", 2), e(Kind.FAILED, false, 5600, "backup.service"), e(Kind.FAILED, true, 5700, "backup.service"))
    val badSnap = snap.copy(disks = listOf(snap.disks[0], Disk("/data", "sdb", 100 * G, 92 * G, 8 * G)), watch = snap.watch + ("my-app.service" to Watch("failed", "failed", 0)))
    private fun page(t: String) = com.polemarxos.serverdashboard.addon.Page(t, "i.html", emptyList())
    val addon = com.polemarxos.serverdashboard.addon.Addon("shop", "My shop", "1.4.0", "me", "Orders and stock of the shop that runs on the server.", listOf(page("Orders"), page("Stock")), com.polemarxos.serverdashboard.addon.Source("me/addons", "Shop.zip", "shop-"))
    val views = Views(terminal = { m -> File(System.getProperty("outDir") ?: ".", "docs/terminal.png").takeIf { it.exists() }?.let { f -> androidx.compose.foundation.Image(android.graphics.BitmapFactory.decodeFile(f.path).asImageBitmap(), null, m, alignment = androidx.compose.ui.Alignment.TopStart, contentScale = androidx.compose.ui.layout.ContentScale.FillWidth) } }, addon = {})
    val ui = Ui(servers = listOf(server), selected = "a", live = mapOf("a" to live), events = events, checked = now - 420_000, settings = com.polemarxos.serverdashboard.data.Settings(alerts = true), terminal = Terminal.Now(Terminal.State.OPEN, "a"), addons = AddonsUi(listOf(addon), hasKey = true), version = "1.0.0", language = "el")
    val bad = ui.copy(live = mapOf("a" to live.copy(snap = badSnap, active = broken, units = units.map { if (it.short == "my-app") it.copy(active = "failed", sub = "failed") else it })))
}

/** Every screen at 320 dp with 130 % text, both languages and themes → app/build/layout; store pictures with -Pscreenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h780dp-xhdpi")
class Screens {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var content by mutableStateOf<@Composable () -> Unit>({})
    private var started = false
    private val root = File(System.getProperty("outDir") ?: ".")
    private val write = System.getProperty("screenshots") == "true"

    private fun local(lang: String, dark: Boolean, scale: Float): Context {
        val c = Configuration(rule.activity.resources.configuration)
        c.setLocale(Locale.forLanguageTag(lang)); c.fontScale = scale
        c.uiMode = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        return rule.activity.createConfigurationContext(c)
    }

    private fun show(lang: String, dark: Boolean, scale: Float, block: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        if (!started) { rule.setContent { content() }; started = true }
        val ctx = local(lang, dark, scale)
        val fresh = Any()
        content = {
            key(fresh) {
                CompositionLocalProvider(LocalContext provides ctx, LocalConfiguration provides ctx.resources.configuration, LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    DashboardTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT, false, block)
                }
            }
        }
        repeat(4) { rule.waitForIdle(); rule.mainClock.advanceTimeBy(500) }
        rule.waitForIdle()
    }

    private fun settle() = repeat(4) { rule.waitForIdle(); rule.mainClock.advanceTimeBy(300) }
    private fun save(v: View, path: String) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        if (write) File(root, path).apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun page() = rule.activity.window.decorView
    private fun dialog() = ShadowDialog.getLatestDialog().window!!.decorView

    /** Tall enough to see the whole page. */
    @Test @Config(sdk = [35], qualifiers = "w320dp-h1500dp-xhdpi") fun everything() {
        val none = Actions.None
        for (lang in listOf("en", "el")) for (dark in listOf(false, true)) {
            val t = "app/build/layout/$lang-${if (dark) "dark" else "light"}"
            fun shot(n: String, ui: Ui) { show(lang, dark, 1.3f) { AppScreen(ui, {}, none, now = Demo.now, views = Demo.views) }; save(page(), "$t-$n.png") }
            for (tab in Tab.entries) shot(tab.name.lowercase(), Demo.ui.copy(tab = tab))
            shot("bad", Demo.bad); shot("badservices", Demo.bad.copy(tab = Tab.SERVICES))
            shot("offline", Demo.ui.copy(live = mapOf("a" to Demo.live.copy(connected = false, fail = Fail.SILENT, active = Demo.events.subList(3, 4)))))
            shot("phone", Demo.ui.copy(live = mapOf("a" to Demo.live.copy(connected = false, fail = Fail.PHONE_OFFLINE))))
            shot("connecting", Demo.ui.copy(live = emptyMap(), servers = listOf(Demo.server.copy(watched = emptySet()))))
            shot("permissions", Demo.ui.copy(tab = Tab.ALERTS, phone = Phone(false, false, true), events = emptyList(), checked = Demo.now - 90_000_000, checking = true))
            shot("off", Demo.ui.copy(tab = Tab.ALERTS, settings = com.polemarxos.serverdashboard.data.Settings(), phone = Phone(false, false, true)))
            shot("shellended", Demo.ui.copy(tab = Tab.TERMINAL, terminal = Terminal.Now(Terminal.State.ENDED, "a", Fail.SILENT)))
            shot("addonsnew", Demo.ui.copy(tab = Tab.ADDONS, addons = AddonsUi(listOf(Demo.addon), mapOf("shop" to com.polemarxos.serverdashboard.addon.Newer("1.5.0", "", "")))))
            shot("addonsnone", Demo.ui.copy(tab = Tab.ADDONS, addons = AddonsUi())); shot("addonask", Demo.ui.copy(tab = Tab.ADDONS, addons = AddonsUi(pending = Demo.addon))); save(dialog(), "$t-addonask.png")
            shot("first", Ui()); shot("form", Demo.ui.copy(editing = Form.of(Demo.server), form = FormUi(keyName = "ssh-key.key", wantsPassphrase = true, fail = Fail.HOST_KEY)))
            shot("trust", Ui(form = FormUi(newHostKey = "ssh-ed25519 q3v0bY5kVqHn0b1rYJXo8m1cXl0eJmCkQ2m1Yy0r7dE"))); save(dialog(), "$t-trust.png")
            shot("log", Demo.ui.copy(log = LogUi("nginx.service", (1..30).joinToString("\n") { "2026-12-31T09:%02d:00+0200 my-server nginx[812]: request $it served in 12 ms".format(it) })))
        }
    }

    @Test fun pictures() {
        val shots = listOf(Demo.ui, Demo.bad, Demo.ui.copy(tab = Tab.SERVICES), Demo.ui.copy(tab = Tab.TERMINAL), Demo.ui.copy(tab = Tab.ADDONS), Demo.ui.copy(tab = Tab.ALERTS))
        for (lang in listOf("en", "el")) for ((i, u) in shots.withIndex()) {
            show(lang, i == 1, 1f) { AppScreen(u, {}, Actions.None, now = Demo.now, views = Demo.views) }
            save(page(), "docs/screenshots/${if (lang == "en") "" else "el/"}${i + 1}.png")
        }
    }

    @Test fun taps() {
        val did = mutableListOf<String>()
        val a = object : Actions {
            override fun act(verb: Services.Verb, unit: String) { did += "$verb $unit" }
            override fun watchService(unit: String, on: Boolean) { did += "watch $unit $on" }
            override fun submit(f: Form) { did += "submit ${f.host} ${f.user} ${f.port}" }
        }
        fun click(n: SemanticsNodeInteraction) { n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); settle() }
        show("en", false, 1f) { AppScreen(Demo.ui.copy(tab = Tab.SERVICES), {}, a, now = Demo.now, views = Demo.views) }
        click(rule.onNodeWithContentDescription("Stop watching nginx"))
        rule.onNode(hasSetTextAction()).performTextInput("ssh"); settle()
        rule.onNodeWithText("nginx").assertDoesNotExist()
        rule.onNode(hasText("ssh") and hasClickAction() and hasSetTextAction().not()).performClick(); settle()
        click(rule.onNodeWithText("Stop"))
        rule.onNodeWithText("You may not be able", substring = true).assertExists()
        assertEquals(1, did.size) // nothing happens before the yes
        save(dialog(), "app/build/layout/stop.png")
        click(rule.onAllNodesWithText("Stop").onLast())
        assertEquals(listOf("watch nginx.service false", "STOP ssh.service"), did)

        show("en", false, 1f) { AppScreen(Ui(form = FormUi(keyName = "k")), {}, a, now = Demo.now, views = Demo.views) }
        rule.onNode(hasSetTextAction() and hasText("Address (IP or name)")).performTextInput("a b"); settle()
        rule.onNodeWithText("Connect").assertIsNotEnabled()
        rule.onNode(hasSetTextAction() and hasText("Address (IP or name)")).performTextReplacement("203.0.113.10"); settle()
        click(rule.onNodeWithText("Connect")); assertEquals("submit 203.0.113.10 ubuntu 22", did.last())
    }
}

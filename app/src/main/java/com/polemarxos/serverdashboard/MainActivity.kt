package com.polemarxos.serverdashboard

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings as Sys
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.core.os.LocaleListCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.polemarxos.serverdashboard.core.*
import com.polemarxos.serverdashboard.data.DebugLog
import com.polemarxos.serverdashboard.data.Settings
import com.polemarxos.serverdashboard.data.Store
import com.polemarxos.serverdashboard.data.ThemeMode
import com.polemarxos.serverdashboard.net.NewHostKey
import com.polemarxos.serverdashboard.net.Secret
import com.polemarxos.serverdashboard.net.Ssh
import com.polemarxos.serverdashboard.net.SshError
import com.polemarxos.serverdashboard.ui.*
import com.polemarxos.serverdashboard.update.Updater
import com.polemarxos.serverdashboard.work.Check
import com.polemarxos.serverdashboard.addon.Addon
import com.polemarxos.serverdashboard.addon.Addons
import com.polemarxos.serverdashboard.addon.BadAddon
import com.polemarxos.serverdashboard.web.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import java.util.UUID

/** What must survive turning the phone, but not the end of the process: above all the key that was just picked. */
private object Draft {
    var key by mutableStateOf<ByteArray?>(null)
    var editing by mutableStateOf<Form?>(null)
    var form by mutableStateOf(FormUi())
    var hostKey = ""
    var job: Job? = null
    var log by mutableStateOf<LogUi?>(null)
    var message by mutableStateOf<Pair<String, String>?>(null)
    var tab by mutableStateOf(Tab.STATUS)
    var checking by mutableStateOf(false)
    var addon by mutableStateOf<Pair<Addon, java.io.File>?>(null)
    var addonError by mutableStateOf<Int?>(null)
    var addonBusy by mutableStateOf(false)
    var page by mutableStateOf<Pair<String, Int>?>(null)
}

class MainActivity : AppCompatActivity(), Actions {
    private val again = MutableStateFlow(0)
    private var phone by mutableStateOf(Phone())
    private val snackbar = SnackbarHostState()

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        look()
        if (!ok && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openNotificationSettings()
    }
    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) readKey(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) fromNotification(intent)
        runCatching { Check.schedule(this) }.onFailure { DebugLog.error("schedule", it) }
        UpdateUi.onDownload = ::downloadUpdate
        setContent {
            val servers by Store.servers.collectAsStateWithLifecycle()
            val selected by Store.selected.collectAsStateWithLifecycle()
            val live by Hub.live.collectAsStateWithLifecycle()
            val events by Store.events.collectAsStateWithLifecycle()
            val settings by Store.settings.collectAsStateWithLifecycle()
            val checked by Store.checked.collectAsStateWithLifecycle()
            val shell by Terminal.now.collectAsStateWithLifecycle()
            val addons by Addons.all.collectAsStateWithLifecycle()
            val newer by Addons.newer.collectAsStateWithLifecycle()
            val hasKey by Addons.hasKey.collectAsStateWithLifecycle()
            val dark = when (settings.theme) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
            LaunchedEffect(dark) { WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } }
            LaunchedEffect(Draft.tab, Draft.editing) { Hub.wantUnits = Draft.tab == Tab.SERVICES; if (Hub.wantUnits) runCatching { Hub.refreshUnits(Store.selected.value) }.onFailure { if (it is CancellationException) throw it } }
            DashboardTheme(settings.theme, settings.dynamicColor) {
                AppScreen(
                    Ui(Draft.tab, servers, selected, live, events, settings, checked[selected] ?: 0, Draft.checking, phone,
                        AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore('-'), BuildConfig.VERSION_NAME, Draft.editing, Draft.form, Draft.log, Draft.message, shell,
                        AddonsUi(addons, newer, hasKey, Draft.addonBusy, Draft.addon?.first, Draft.addonError, Draft.page?.let { (id, n) -> addons.find { it.id == id }?.takeIf { n < it.pages.size }?.let { it to n } })),
                    { Draft.tab = it }, this, snackbar, views = views,
                )
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(Store.selected, again) { id, n -> id to n }.collectLatest { (id, _) -> if (id.isNotEmpty()) withContext(Dispatchers.Default) { Hub.watch(id) } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); fromNotification(intent) }

    private fun fromNotification(i: Intent) {
        val id = i.getStringExtra("server") ?: return
        if (Store.server(id) != null) { Store.select(id); Draft.tab = Tab.STATUS; Draft.log = null }
    }

    override fun onStart() { super.onStart(); Side.back(); autoUpdate() }
    override fun onStop() { super.onStop(); looking?.cancel(); if (!isChangingConfigurations) Side.leave(Store.settings.value.alerts, answer?.isActive == true) }
    override fun onDestroy() { super.onDestroy(); if (isFinishing) Side.close() }

    // ---- terminal and add-ons ----

    private var answer: CompletableDeferred<Uri?>? = null
    private val openAny = registerForActivityResult(ActivityResultContracts.OpenDocument()) { answer?.complete(it) }
    private val createAny = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { answer?.complete(it) }
    private val oneFile = kotlinx.coroutines.sync.Mutex()
    private suspend fun ask(go: () -> Unit): Uri? = oneFile.withLock {
        withContext(Dispatchers.Main) { val d = CompletableDeferred<Uri?>(); answer = d; try { go(); d.await() } catch (e: android.content.ActivityNotFoundException) { say(R.string.no_picker); null } }
    }
    private val views = Views(files = object : Files {
        override suspend fun open() = ask { openAny.launch(arrayOf("*/*")) }
        override suspend fun create(name: String) = ask { createAny.launch(name) }
    })

    override fun startShell(cols: Int, rows: Int) = Terminal.open(Store.selected.value, cols, rows)
    override fun endShell() = Terminal.end()

    private fun addonWork(f: suspend () -> Unit) {
        if (Draft.addonBusy) return
        Draft.addonBusy = true; Draft.addonError = null
        Hub.scope.launch(Dispatchers.Main) {
            try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                DebugLog.log("add-on: ${e.javaClass.simpleName}: ${e.message}")
                Draft.addonError = when ((e as? BadAddon)?.why) {
                    BadAddon.Why.NOT_ADDON -> R.string.bad_addon; BadAddon.Why.WINDOWS_ONLY -> R.string.bad_windows; BadAddon.Why.TOO_NEW -> R.string.bad_new
                    BadAddon.Why.TOO_BIG -> R.string.bad_big; BadAddon.Why.CHANGED -> R.string.bad_changed; null -> R.string.addon_failed
                }
            } finally { Draft.addonBusy = false }
        }
    }

    override fun pickAddon() = addonWork {
        val u = ask { openAny.launch(arrayOf("*/*")) } ?: return@addonWork
        Draft.addon = Addons.unpack(withContext(Dispatchers.IO) { contentResolver.openInputStream(u)!! })
    }

    override fun acceptAddon() { val (a, d) = Draft.addon ?: return; Draft.addon = null; addonWork { withContext(Dispatchers.IO) { Addons.accept(a, d) } } }
    override fun refuseAddon() { Draft.addon?.second?.let(Addons::refuse); Draft.addon = null }
    override fun closeAddonError() { Draft.addonError = null }
    override fun openAddon(id: String, page: Int) { if (com.polemarxos.serverdashboard.web.Web.possible) Draft.page = id to page else Draft.addonError = R.string.old_webview }
    override fun closeAddon() { Draft.page = null }
    override fun removeAddon(id: String) {
        val a = Addons.all.value.find { it.id == id }
        a?.pages?.forEach { android.webkit.WebStorage.getInstance().deleteOrigin(com.polemarxos.serverdashboard.web.AddonHost.origin(a, it)) }
        Addons.remove(id)
    }
    override fun checkAddons() = addonWork { if (Addons.check() > 0) Draft.addonError = if (Addons.hasKey.value) R.string.addon_check_failed else R.string.addon_check_key else if (Addons.newer.value.isEmpty()) say(R.string.addons_newest) }
    override fun updateAddon(a: Addon) = addonWork { Addons.update(a) }
    override fun setGithubKey(key: String) { Addons.setKey(key); if (key.isNotBlank()) checkAddons() }

    override fun onResume() { super.onResume(); look() }

    private fun look() {
        phone = Phone(Notify.allowed(this), getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName), Build.MANUFACTURER.equals("xiaomi", true))
    }

    private fun say(text: Int) { lifecycleScope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(getString(text)) } }
    private fun openSafely(i: Intent): Boolean = runCatching { startActivity(i) }.isSuccess

    // ---- server ----

    override fun select(id: String) = Store.select(id)
    override fun retry() { again.value++ }

    override fun edit(id: String?) {
        val s = id?.let(Store::server)
        Draft.job?.cancel()
        Draft.key = null
        Draft.hostKey = s?.hostKey.orEmpty()
        Draft.form = FormUi(keyName = if (s?.withKey == true) s.keyName.ifEmpty { "key" } else "")
        Draft.editing = if (s == null) Form() else Form.of(s)
    }

    override fun closeForm() { Draft.job?.cancel(); Draft.key = null; Draft.editing = null; Draft.form = FormUi() }
    override fun pickKey() { runCatching { pick.launch(arrayOf("*/*")) }.onFailure { say(R.string.no_picker) } }

    private fun readKey(uri: Uri) {
        lifecycleScope.launch {
            val (name, bytes) = withContext(Dispatchers.IO) {
                val name = runCatching { contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
                name to runCatching { contentResolver.openInputStream(uri)!!.use { s -> val b = ByteArray(65_537); var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }; b.copyOf(n) } }.getOrNull()
            }
            val wants = bytes?.takeIf { it.size <= 65_536 }?.let(Ssh::wantsPassphrase)
            if (bytes == null || wants == null) {
                val public = bytes != null && Regex("^(ssh-|ecdsa-)").containsMatchIn(String(bytes.copyOf(minOf(bytes.size, 20)), Charsets.ISO_8859_1))
                Draft.form = Draft.form.copy(keyError = if (public) R.string.key_public else R.string.key_wrong)
            } else {
                Draft.key = bytes
                Draft.form = Draft.form.copy(keyName = name ?: "key", keyError = null, wantsPassphrase = wants, fail = null)
            }
        }
    }

    override fun submit(f: Form) {
        val (user, host, port) = Fmt.address(f.host) ?: return
        val old = f.id.takeIf { it.isNotEmpty() }?.let(Store::server)
        val s = Server(
            old?.id ?: UUID.randomUUID().toString(), f.name.trim().ifEmpty { "Server" }, host, port ?: f.port.toIntOrNull() ?: 22, (user ?: f.user).trim(), f.withKey,
            if (f.withKey) Draft.form.keyName else "", "", f.cpu, f.ram, f.disk, f.offline, f.failed,
        )
        val same = old != null && old.host == s.host && old.port == s.port
        val stored = old?.takeIf { it.withKey == f.withKey }?.let { Store.secret(it.id) }
        val secret = when {
            f.withKey && Draft.key != null -> Secret(Draft.key, f.password)
            f.withKey -> stored
            f.password.isNotEmpty() -> Secret(null, f.password)
            else -> stored
        }
        if (secret == null) { Draft.form = Draft.form.copy(fail = Fail.KEY_FILE); return }
        // Another address is another server: its key must be accepted anew.
        val hostKey = if (old == null || same) Draft.hostKey else Draft.hostKey.takeIf { it != old.hostKey }.orEmpty()
        val full = s.copy(hostKey = hostKey)
        if (old != null && same && old.user == s.user && secret === stored && hostKey == old.hostKey) { finish(full, null); return }
        Draft.form = Draft.form.copy(busy = true, fail = null, newHostKey = null)
        Draft.job?.cancel()
        Draft.job = lifecycleScope.launch {
            try {
                Hub.tryLogin(full, secret)
                finish(full, secret)
            } catch (e: CancellationException) { throw e } catch (e: NewHostKey) {
                Draft.form = Draft.form.copy(busy = false, newHostKey = e.hostKey)
            } catch (e: Exception) {
                DebugLog.log("login: ${e.javaClass.simpleName}: ${e.message}")
                val why = (e as? SshError)?.why ?: Fail.OTHER
                Draft.form = Draft.form.copy(busy = false, fail = if (why.away && !withContext(Dispatchers.IO) { Hub.onlineProbe() }) Fail.PHONE_OFFLINE else why)
            } finally {
                if (Draft.form.busy) Draft.form = Draft.form.copy(busy = false)
            }
        }
    }

    private fun finish(s: Server, secret: Secret?) {
        try {
            // Services chosen in the meantime are not lost.
            Store.save(s.copy(watched = Store.server(s.id)?.watched.orEmpty()), secret)
        } catch (e: Exception) { DebugLog.error("save", e); say(R.string.save_failed); return }
        Store.select(s.id)
        Side.close()
        Draft.key = null; Draft.editing = null; Draft.form = FormUi(); Draft.hostKey = ""
        Check.schedule(this)
        retry()
            }

    override fun acceptHostKey(f: Form) { Draft.hostKey = Draft.form.newHostKey ?: return; submit(f) }
    override fun forgetHostKey(f: Form) { Draft.hostKey = ""; submit(f) }
    override fun dismissHostKey() { Draft.form = Draft.form.copy(newHostKey = null) }

    override fun remove(id: String) {
        closeForm()
        Side.close(); Store.remove(id); Hub.forget(id); Notify.forget(this, id)
        Check.schedule(this)
    }

    // ---- services ----

    override fun act(verb: Services.Verb, unit: String) {
        val id = Store.selected.value
        Hub.scope.launch {
            val answer = try { Hub.act(id, verb, unit) } catch (e: Exception) { DebugLog.log("$verb: ${e.message}"); e.message.orEmpty() }
            if (answer != null) withContext(Dispatchers.Main) { Draft.message = unit to DebugLog.clean(answer) }
        }
    }

    override fun closeMessage() { Draft.message = null }

    override fun watchService(unit: String, on: Boolean) {
        Store.change(Store.selected.value) { it.copy(watched = if (on) it.watched + unit else it.watched - unit) }
    }

    override fun openLogs(unit: String) {
        Draft.log = LogUi(unit)
        val id = Store.selected.value
        lifecycleScope.launch {
            val r = try { LogUi(unit, Hub.logs(id, unit)) } catch (e: CancellationException) { throw e } catch (e: Exception) { LogUi(unit, fail = true) }
            if (Draft.log?.unit == unit) Draft.log = r
        }
    }

    override fun closeLogs() { Draft.log = null }

    override fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", text))
        if (Build.VERSION.SDK_INT < 33) say(R.string.copied)
    }

    // ---- alerts ----

    override fun setAlerts(on: Boolean) {
        Store.update { it.copy(alerts = on) }
        Check.schedule(this)
        if (!on) Notify.clear(this) else if (!phone.notifications) allowNotifications()
    }

    override fun setEvery(minutes: Int) { Store.update { it.copy(every = minutes) }; Check.schedule(this) }

    override fun checkNow() {
        if (Draft.checking) return
        Draft.checking = true
        Hub.scope.launch {
            try { Hub.checkAll() } finally { withContext(NonCancellable + Dispatchers.Main) { Draft.checking = false } }
        }
    }

    override fun testNotification() = Notify.test(this)

    override fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        else openNotificationSettings()
    }

    private fun openNotificationSettings() { openSafely(Intent(Sys.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Sys.EXTRA_APP_PACKAGE, packageName)) }

    override fun allowBattery() {
        if (!openSafely(Intent(Sys.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))) openSafely(Intent(Sys.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    override fun openAutostart() {
        val i = Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        if (!openSafely(i)) openSafely(Intent(Sys.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    override fun clearEvents() = Store.clearEvents()

    // ---- app ----

    override fun updateSettings(f: (Settings) -> Settings) = Store.update(f)
    override fun setLanguage(tag: String) = AppCompatDelegate.setApplicationLocales(if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag))
    override fun openWebsite() { openSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://polemarxos.github.io/"))) }
    override fun clearLog() = DebugLog.clear()

    /** Looking for new versions happens only while the app is on the screen. */
    private var looking: Job? = null

    private fun autoUpdate() {
        looking?.cancel()
        looking = lifecycleScope.launch { lookForApp(); runCatching { Addons.checkIfDue() }.onFailure { if (it is CancellationException) throw it } }
    }

    private suspend fun lookForApp() {
        val t = System.currentTimeMillis()
        if (!Store.settings.value.autoUpdate || !Updater.autoCheckDue(Store.lastUpdateCheck(), t)) return
        run {
            val r = try { Updater.check().also { Store.setLastUpdateCheck(t) } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (r != null && UpdateUi.state == null) UpdateUi.state = UpdateState.Available(r)
        }
    }

    override fun checkUpdate() {
        UpdateUi.state = UpdateState.Checking
        lifecycleScope.launch {
            UpdateUi.state = try { Updater.check()?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate } catch (e: CancellationException) { throw e } catch (e: Exception) { UpdateState.Failed(e.message.orEmpty()) }
        }
    }

    private fun downloadUpdate(r: Updater.Release) {
        if (!Updater.canInstall(this)) { openSafely(Updater.allowInstallIntent(this)); return }
        UpdateUi.state = UpdateState.Downloading(0f)
        lifecycleScope.launch {
            try {
                val apk = Updater.download(this@MainActivity, r) { UpdateUi.state = UpdateState.Downloading(it) }
                UpdateUi.state = null
                Updater.install(this@MainActivity, apk)
            } catch (e: CancellationException) { UpdateUi.state = null; throw e } catch (e: Exception) { UpdateUi.state = UpdateState.Failed(e.message.orEmpty()) }
        }
    }
}

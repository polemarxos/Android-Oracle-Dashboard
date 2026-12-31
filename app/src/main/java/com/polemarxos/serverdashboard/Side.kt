package com.polemarxos.serverdashboard

import com.jcraft.jsch.ChannelShell
import com.polemarxos.serverdashboard.core.Fail
import com.polemarxos.serverdashboard.data.DebugLog
import com.polemarxos.serverdashboard.net.Ssh
import com.polemarxos.serverdashboard.net.SshError
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * The connection of the terminal and the add-ons. It is there only while they are used: nothing keeps it alive in the
 * background. With the notifications switched off it is closed the moment the app is left, else after [LINGER].
 */
object Side {
    const val LINGER = 5 * 60_000L
    private var held: Pair<String, Ssh>? = null
    private var closing: Job? = null

    @Synchronized
    fun ssh(id: String): Ssh {
        held?.let { (i, s) -> if (i == id) return s; held = null; Hub.scope.launch(Dispatchers.IO) { s.close() } }
        val server = com.polemarxos.serverdashboard.data.Store.server(id) ?: throw SshError(Fail.OTHER, message = "No server")
        return Hub.connection(server).also { held = id to it }
    }

    @Synchronized
    fun close() {
        Terminal.end()
        val s = held?.second ?: return
        held = null
        Hub.scope.launch(Dispatchers.IO) { s.close() }
    }

    /** The app is no longer on the screen. While the user picks a file for it, the app is still in use. */
    fun leave(alerts: Boolean, picking: Boolean) { if (alerts || picking) left() else { closing?.cancel(); closing = null; close() } }

    fun left(after: Long = LINGER) { closing?.cancel(); closing = Hub.scope.launch { delay(after); close() } }
    fun back() { closing?.cancel(); closing = null }
}

/** One shell. It outlives the screen that shows it, so a new screen gets the last output again. */
object Terminal {
    enum class State { NONE, CONNECTING, OPEN, ENDED }
    data class Now(val state: State = State.NONE, val server: String = "", val fail: Fail? = null)

    private const val KEEP = 256 * 1024
    private val _now = MutableStateFlow(Now())
    val now: StateFlow<Now> = _now
    private var channel: ChannelShell? = null
    private var input: OutputStream? = null
    private var job: Job? = null
    private var past = ByteArrayOutputStream()
    private var screen: ((ByteArray) -> Unit)? = null
    private val writer = Dispatchers.IO.limitedParallelism(1)

    fun open(id: String, cols: Int, rows: Int) {
        end()
        synchronized(this) { past = ByteArrayOutputStream() }
        _now.value = Now(State.CONNECTING, id)
        job = Hub.scope.launch(Dispatchers.IO) {
            var ch: ChannelShell? = null
            try {
                ch = Side.ssh(id).shell(cols, rows)
                ch.setOutputStream(com.polemarxos.serverdashboard.net.Pieces { show(it) })
                val to = ch.outputStream
                ch.connect(15_000)
                ensureActive()
                channel = ch; input = to
                _now.value = Now(State.OPEN, id)
                while (ch.isConnected && !ch.isClosed) delay(100)
                _now.value = Now(State.ENDED, id)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                DebugLog.log("terminal: ${e.javaClass.simpleName}: ${e.message}")
                _now.value = Now(State.ENDED, id, Hub.why(e))
            } finally {
                ch?.disconnect()
                if (channel === ch) { channel = null; input = null }
            }
        }
    }

    @Synchronized
    private fun show(b: ByteArray) {
        if (past.size() > KEEP * 2) { val all = past.toByteArray(); past = ByteArrayOutputStream(); past.write(all, all.size - KEEP, KEEP) }
        past.write(b)
        screen?.invoke(b)
    }

    /** Gives everything so far; what comes later goes to [to]. */
    @Synchronized
    fun attach(to: (ByteArray) -> Unit): ByteArray { screen = to; return past.toByteArray() }

    @Synchronized
    fun detach(from: (ByteArray) -> Unit) { if (screen === from) screen = null }

    fun type(b: ByteArray) {
        val to = input ?: return
        Hub.scope.launch(writer) { runCatching { to.write(b); to.flush() } }
    }

    fun resize(cols: Int, rows: Int) { val c = channel ?: return; Hub.scope.launch(writer) { runCatching { c.setPtySize(cols, rows, 0, 0) } } }

    fun end() {
        job?.cancel(); job = null
        channel?.let { c -> Hub.scope.launch(Dispatchers.IO) { c.disconnect() } }
        channel = null; input = null
        _now.value.let { if (it.state == State.OPEN || it.state == State.CONNECTING) _now.value = Now(State.ENDED, it.server) }
    }
}

package com.polemarxos.serverdashboard.net

import com.jcraft.jsch.*
import com.polemarxos.serverdashboard.core.Fail
import com.polemarxos.serverdashboard.core.Server
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Base64
import kotlin.coroutines.coroutineContext

/** Private key (as bytes of its file) with its passphrase, or the password. */
class Secret(val key: ByteArray?, val password: String)

class SshError(val why: Fail, cause: Throwable? = null, message: String? = null) : Exception(message ?: cause?.message ?: why.name, cause)

/** The server showed a key that nobody accepted yet. Nothing was sent to log in. */
class NewHostKey(val hostKey: String) : Exception("New host key")

class Answer(val code: Int, val text: String)

/** One connection, kept open between the checks. Commands run on channels of their own, also at the same time. */
class Ssh(private val server: Server, private val secret: Secret) : Closeable {
    private val lock = Mutex()
    @Volatile private var session: Session? = null
    @Volatile private var closed = false

    suspend fun run(command: String, timeoutMs: Long = 20_000): Answer = withContext(Dispatchers.IO) {
        val s = connect()
        val ch = try {
            s.openChannel("exec") as ChannelExec
        } catch (e: JSchException) { drop(); throw problem(e) }
        try {
            ch.setCommand(command)
            ch.setInputStream(null)
            val input = ch.inputStream
            ch.connect(15_000)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            val end = System.nanoTime() + timeoutMs * 1_000_000
            while (true) {
                coroutineContext.ensureActive()
                while (input.available() > 0 && out.size() < MAX) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n)
                }
                if (ch.isClosed && input.available() <= 0 || out.size() >= MAX) break
                if (System.nanoTime() > end) throw SocketTimeoutException("The command took too long")
                runInterruptible { Thread.sleep(15) }
            }
            Answer(ch.exitStatus, out.toString("UTF-8"))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            drop(); throw problem(e)
        } finally { ch.disconnect() }
    }

    /** Checks address, server key and login. */
    suspend fun open() { withContext(Dispatchers.IO) { connect() } }

    private suspend fun connect(): Session = lock.withLock {
        session?.let { if (it.isConnected) return@withLock it }
        if (closed) throw SshError(Fail.OTHER, message = "Closed")
        val jsch = JSch()
        val pinned = Pinned(server.hostKey)
        jsch.hostKeyRepository = pinned
        if (server.withKey) try {
            val key = secret.key ?: throw SshError(Fail.KEY_FILE, message = "No key")
            val pass = secret.password.toByteArray()
            val pair = KeyPair.load(jsch, key.clone(), null)
            if (pair.isEncrypted && !pair.decrypt(pass.clone())) throw SshError(Fail.KEY_FILE, message = "Wrong passphrase")
            pair.dispose()
            jsch.addIdentity("key", key.clone(), null, pass)
        } catch (e: JSchException) { throw SshError(Fail.KEY_FILE, e) }
        val s = jsch.getSession(server.user, server.host, server.port)
        if (!server.withKey) s.setPassword(secret.password)
        s.userInfo = Silent
        s.setConfig("StrictHostKeyChecking", "yes")
        s.setConfig("PreferredAuthentications", if (server.withKey) "publickey" else "password,keyboard-interactive")
        s.setConfig("MaxAuthTries", "2")
        // Ask for the same kind of key that was accepted, else a server with several keys would look like another one.
        pinned.algorithm?.let { a -> s.setConfig("server_host_key", if (a == "ssh-rsa") "rsa-sha2-512,rsa-sha2-256" else a) }
        s.serverAliveInterval = 15_000
        s.serverAliveCountMax = 2
        try {
            s.connect(12_000)
        } catch (e: JSchException) {
            s.disconnect()
            pinned.seen?.let { throw NewHostKey(it) }
            if (pinned.changed) throw SshError(Fail.HOST_KEY, e)
            throw problem(e)
        }
        if (closed) { s.disconnect(); throw SshError(Fail.OTHER, message = "Closed") }
        session = s
        s
    }

    private fun drop() { session?.disconnect(); session = null }

    override fun close() { closed = true; drop() }

    private object Silent : UserInfo, UIKeyboardInteractive {
        override fun getPassphrase(): String? = null
        override fun getPassword(): String? = null
        override fun promptPassword(message: String?) = false
        override fun promptPassphrase(message: String?) = false
        override fun promptYesNo(message: String?) = false
        override fun showMessage(message: String?) {}
        override fun promptKeyboardInteractive(d: String?, n: String?, i: String?, p: Array<out String>?, e: BooleanArray?): Array<String>? = null
    }

    /** Knows exactly one key: the accepted one. */
    private class Pinned(private val accepted: String) : HostKeyRepository {
        val algorithm = accepted.substringBefore(' ', "").ifEmpty { null }
        var seen: String? = null
        var changed = false

        override fun check(host: String, key: ByteArray): Int {
            val now = describe(key)
            return when {
                accepted.isEmpty() -> { seen = now; HostKeyRepository.NOT_INCLUDED }
                now == accepted -> HostKeyRepository.OK
                else -> { changed = true; HostKeyRepository.CHANGED }
            }
        }

        override fun add(hostkey: HostKey?, ui: UserInfo?) {}
        override fun remove(host: String?, type: String?) {}
        override fun remove(host: String?, type: String?, key: ByteArray?) {}
        override fun getKnownHostsRepositoryID() = "accepted"
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
    }

    companion object {
        private const val MAX = 2_000_000

        init {
            // Android has none of the newer Java classes that the library would take by itself.
            JSch.setConfig("xdh", "com.jcraft.jsch.bc.XDH")
            JSch.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519")
            JSch.setConfig("ssh-ed448", "com.jcraft.jsch.bc.SignatureEd448")
            JSch.setConfig("keypairgen.eddsa", "com.jcraft.jsch.bc.KeyPairGenEdDSA")
            JSch.setConfig("keypairgen_fromprivate.eddsa", "com.jcraft.jsch.bc.KeyPairGenEdDSA")
        }

        /** "ssh-ed25519 SHA256", as `ssh-keygen -lf` shows it. */
        fun describe(key: ByteArray): String {
            val n = ((key[0].toInt() and 255) shl 24) or ((key[1].toInt() and 255) shl 16) or ((key[2].toInt() and 255) shl 8) or (key[3].toInt() and 255)
            return String(key, 4, n) + " " + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key))
        }

        /** Can the file be used, and does it want a passphrase? Null when it is no private key. */
        fun wantsPassphrase(key: ByteArray): Boolean? = runCatching {
            JSch.getConfig("xdh")
            KeyPair.load(JSch(), key.clone(), null).let { p -> p.isEncrypted.also { p.dispose() } }
        }.getOrNull()

        fun problem(e: Throwable): SshError {
            if (e is SshError) return e
            val all = generateSequence(e) { it.cause }.take(6).toList()
            val text = all.joinToString(" ") { it.message.orEmpty() }.lowercase()
            val why = when {
                all.any { it is UnknownHostException } -> Fail.NAME
                "auth fail" in text || "auth cancel" in text || "too many authentication" in text || "userauth" in text -> Fail.LOGIN
                all.any { it is ConnectException } && "refused" in text -> Fail.REFUSED
                all.any { it is SocketTimeoutException } || "timeout" in text || "timed out" in text || "unreachable" in text || "no route" in text -> Fail.SILENT
                "algorithm negotiation" in text -> Fail.OTHER
                all.any { it is java.io.IOException } || "connection is closed" in text || "session is down" in text || "end of io" in text || "channel is not opened" in text -> Fail.BROKEN
                else -> Fail.OTHER
            }
            return SshError(why, e)
        }
    }
}

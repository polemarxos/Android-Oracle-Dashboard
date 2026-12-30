package com.polemarxos.serverdashboard

import com.polemarxos.serverdashboard.core.Server
import com.polemarxos.serverdashboard.net.Secret
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files

/** A real OpenSSH server on this computer. Only systemctl, journalctl and sudo are stand-ins. */
class FakeServer {
    val dir: File = Files.createTempDirectory("sshd").toFile()
    val port = ServerSocket(0).use { it.localPort }
    private val state = File(dir, "state").apply { mkdirs() }
    private var process: Process? = null

    init {
        for ((n, a) in listOf("host" to "ed25519", "host2" to "ed25519", "hostrsa" to "rsa", "ed" to "ed25519", "ec" to "ecdsa", "other" to "ed25519")) keygen("-q", "-t", a, "-N", "", "-f", n)
        keygen("-q", "-t", "rsa", "-b", "2048", "-m", "PEM", "-N", "", "-f", "oracle") // what Oracle Cloud gives
        keygen("-q", "-t", "ed25519", "-N", "open sesame", "-f", "locked")
        File(dir, "authorized").writeText(listOf("ed", "ec", "oracle", "locked").joinToString("") { File(dir, "$it.pub").readText() })
        val bin = File(dir, "bin").apply { mkdirs() }
        script(bin, "sudo", "[ \"$1\" = -n ] && shift\n[ -e $state/nosudo ] && { echo 'sudo: a password is required' >&2; exit 1; }\nexec \"$@\"")
        script(bin, "journalctl", "echo \"2026-12-31T01:20:00+0200 server log of $2\"")
        script(bin, "systemctl", """
            verb=; unit=
            for a in "$@"; do case "${'$'}a" in --failed) verb=failed;; list-units|show|start|stop|restart) verb=${'$'}a;; *.service) unit=${'$'}a;; esac; done
            case ${'$'}verb in
              failed) grep -l '^failed' *.service 2>/dev/null | while read u; do echo "${'$'}u loaded failed failed Text"; done;;
              list-units) for u in *.service; do read a s n < ${'$'}u; echo "${'$'}u loaded ${'$'}a ${'$'}s Text of ${'$'}u"; done;;
              show) read a s n < ${'$'}unit || { a=inactive; s=dead; n=0; }; echo "NRestarts=${'$'}n"; echo "ActiveState=${'$'}a"; echo "SubState=${'$'}s";;
              start|restart) echo "active running 0" > ${'$'}unit;;
              stop) echo "inactive dead 0" > ${'$'}unit;;
            esac
        """.trimIndent(), "cd $state")
        unit("web", "active running 0"); unit("db", "active running 0"); unit("old", "inactive dead 0")
        start()
    }

    private fun script(d: File, name: String, text: String, first: String = "") = File(d, name).run { writeText("#!/bin/sh\n$first\n$text\n"); setExecutable(true) }
    private fun keygen(vararg a: String) = check(ProcessBuilder("ssh-keygen", *a).directory(dir).redirectErrorStream(true).start().waitFor() == 0)

    fun unit(name: String, text: String) = File(state, "$name.service").writeText(text + "\n")
    fun unitState(name: String) = File(state, "$name.service").readText().trim()
    fun noSudo(on: Boolean) { File(state, "nosudo").let { if (on) it.writeText("") else it.delete() } }
    fun key(name: String) = File(dir, name).readBytes()

    fun start(hostKey: String = "host") {
        File(dir, "config").writeText("""
            Port $port
            ListenAddress 127.0.0.1
            HostKey $dir/$hostKey
            HostKey $dir/hostrsa
            PidFile $dir/pid
            StrictModes no
            UsePAM no
            PasswordAuthentication no
            AuthorizedKeysFile $dir/authorized
            SetEnv PATH=$dir/bin:/usr/local/bin:/usr/bin:/bin
            MaxStartups 100
        """.trimIndent() + "\n")
        if (System.getProperty("user.name") == "root") File("/run/sshd").mkdirs()
        process = ProcessBuilder("/usr/sbin/sshd", "-D", "-e", "-f", "$dir/config").redirectErrorStream(true).redirectOutput(File(dir, "log")).start()
        repeat(100) { if (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) return; Thread.sleep(50) }
        error("sshd did not start: " + File(dir, "log").readText())
    }

    /** Also the connections that are open. */
    fun stop() { process?.run { ProcessBuilder("sh", "-c", "p=\$(cat $dir/pid); k=\$(pgrep -P \$p); for x in \$k; do pkill -KILL -P \$x; done; kill -KILL \$p \$k").start().waitFor(); destroyForcibly(); waitFor() }; process = null }

    fun server(hostKey: String = "") = Server("s1", "Oracle", "127.0.0.1", port, System.getProperty("user.name"), hostKey = hostKey)
    fun secret(name: String = "ed", pass: String = "") = Secret(key(name), pass)

    companion object { val possible = File("/usr/sbin/sshd").exists() }
}

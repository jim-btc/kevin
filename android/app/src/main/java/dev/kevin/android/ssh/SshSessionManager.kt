package dev.kevin.android.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import dev.kevin.android.model.AuthType
import dev.kevin.android.model.HostProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Properties

data class ExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

class ExecStream(
    val channel: ChannelExec,
    val input: InputStream,
    val output: OutputStream,
    val error: InputStream,
) : Closeable {
    override fun close() {
        runCatching { output.close() }
        runCatching { channel.disconnect() }
    }
}

class PtyShellStream(
    val channel: ChannelShell,
    val input: InputStream,
    val output: OutputStream,
) : Closeable {
    fun resize(cols: Int, rows: Int) {
        runCatching {
            channel.setPtySize(cols.coerceIn(20, 300), rows.coerceIn(5, 120), 0, 0)
        }
    }

    override fun close() {
        runCatching { output.close() }
        runCatching { channel.disconnect() }
    }
}

/**
 * Localhost-only TCP server bridged over SSH exec channels to a remote Unix domain socket
 * (e.g. `~/Library/Application Support/kevin/host-helper/transcript-index.sock`).
 * Allows standard OkHttp WebSocket & HTTP/1.1 clients to connect to `127.0.0.1:<localPort>`.
 */
class UnixSocketBridge(
    private val serverSocket: ServerSocket,
    private val acceptJob: Job,
) : Closeable {
    val localPort: Int = serverSocket.localPort

    override fun close() {
        acceptJob.cancel()
        runCatching { serverSocket.close() }
    }
}

class SshSessionManager {
    @Volatile
    private var session: Session? = null

    val isConnected: Boolean
        get() = session?.isConnected == true

    suspend fun connect(profile: HostProfile) = withContext(Dispatchers.IO) {
        disconnect()
        val jsch = JSch()

        if (profile.authType == AuthType.PRIVATE_KEY && profile.privateKey.isNotBlank()) {
            val keyBytes = profile.privateKey.trim().toByteArray(Charsets.UTF_8)
            val passBytes = profile.passphrase.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
            jsch.addIdentity("kevin-${profile.id}", keyBytes, null, passBytes)
        }

        val s = jsch.getSession(profile.username.trim(), profile.host.trim(), profile.port)
        if (profile.authType == AuthType.PASSWORD) {
            s.setPassword(profile.password)
            s.userInfo = object : UserInfo, UIKeyboardInteractive {
                override fun getPassphrase(): String? = null
                override fun getPassword(): String = profile.password
                override fun promptPassword(message: String?): Boolean = true
                override fun promptPassphrase(message: String?): Boolean = false
                override fun promptYesNo(message: String?): Boolean = true
                override fun showMessage(message: String?) = Unit
                override fun promptKeyboardInteractive(
                    destination: String?,
                    name: String?,
                    instruction: String?,
                    prompt: Array<out String>?,
                    echo: BooleanArray?,
                ): Array<String> = Array(prompt?.size ?: 1) { profile.password }
            }
        }

        val config = Properties().apply {
            put("StrictHostKeyChecking", "no")
            put(
                "PreferredAuthentications",
                if (profile.authType == AuthType.PRIVATE_KEY) {
                    "publickey,keyboard-interactive,password"
                } else {
                    "password,keyboard-interactive,publickey"
                }
            )
            put("Compression", "none")
        }
        s.setConfig(config)
        s.serverAliveInterval = 15_000
        s.serverAliveCountMax = 3
        s.connect(15_000)
        session = s
    }

    fun disconnect() {
        val current = session
        session = null
        runCatching { current?.disconnect() }
    }

    suspend fun execOneShot(command: String, timeoutMs: Long = 10_000): ExecResult =
        withContext(Dispatchers.IO) {
            val s = session ?: error("SSH session not connected")
            val channel = s.openChannel("exec") as ChannelExec
            channel.setCommand(command)
            val stdoutBuf = ByteArrayOutputStream()
            val stderrBuf = ByteArrayOutputStream()
            val outStream = channel.inputStream
            val errStream = channel.errStream
            val boundedTimeoutMs = timeoutMs.coerceIn(2_000L, 60_000L)
            channel.connect(boundedTimeoutMs.toInt().coerceAtMost(30_000))
            val deadlineMs = System.currentTimeMillis() + boundedTimeoutMs
            try {
                val buf = ByteArray(8192)
                while (isActive) {
                    var readAny = false
                    while (outStream.available() > 0) {
                        val n = outStream.read(buf)
                        if (n <= 0) break
                        stdoutBuf.write(buf, 0, n)
                        readAny = true
                    }
                    while (errStream.available() > 0) {
                        val n = errStream.read(buf)
                        if (n <= 0) break
                        stderrBuf.write(buf, 0, n)
                        readAny = true
                    }
                    if (channel.isClosed) {
                        if (outStream.available() > 0 || errStream.available() > 0) continue
                        break
                    }
                    if (System.currentTimeMillis() >= deadlineMs) {
                        error("SSH command timed out after ${boundedTimeoutMs}ms")
                    }
                    if (!readAny) {
                        delay(20)
                    }
                }
                ExecResult(
                    exitCode = channel.exitStatus,
                    stdout = stdoutBuf.toString(Charsets.UTF_8.name()),
                    stderr = stderrBuf.toString(Charsets.UTF_8.name()),
                )
            } finally {
                runCatching { channel.disconnect() }
            }
        }

    suspend fun openExecStream(command: String): ExecStream = withContext(Dispatchers.IO) {
        val s = session ?: error("SSH session not connected")
        val channel = s.openChannel("exec") as ChannelExec
        channel.setCommand(command)
        val input = channel.inputStream
        val error = channel.errStream
        val output = channel.outputStream
        channel.connect(15_000)
        ExecStream(channel, input, output, error)
    }

    suspend fun openPtyShell(cols: Int = 80, rows: Int = 24): PtyShellStream =
        withContext(Dispatchers.IO) {
            val s = session ?: error("SSH session not connected")
            val channel = s.openChannel("shell") as ChannelShell
            channel.setPty(true)
            channel.setPtyType("xterm-256color", cols.coerceIn(20, 300), rows.coerceIn(5, 120), 0, 0)
            val input = channel.inputStream
            val output = channel.outputStream
            channel.connect(15_000)
            PtyShellStream(channel, input, output)
        }

    /**
     * Bridges local TCP `127.0.0.1:<ephemeral>` to the remote `kevind` Unix socket
     * using macOS `/usr/bin/nc -U` with an automatic Node.js `net.connect` fallback.
     */
    fun startUnixSocketBridge(
        scope: CoroutineScope,
        remoteSocketOverride: String = "",
    ): UnixSocketBridge {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val bridgeCmd = buildUnixSocketBridgeCommand(remoteSocketOverride)

        val job = scope.launch(Dispatchers.IO) {
            while (isActive && !server.isClosed) {
                val client: Socket = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                launch(Dispatchers.IO) {
                    pipeClientToRemoteSocket(client, bridgeCmd)
                }
            }
        }
        return UnixSocketBridge(server, job)
    }

    private fun pipeClientToRemoteSocket(client: Socket, bridgeCmd: String) {
        val s = session
        if (s == null || !s.isConnected) {
            runCatching { client.close() }
            return
        }
        var channel: ChannelExec? = null
        try {
            channel = s.openChannel("exec") as ChannelExec
            channel.setCommand(bridgeCmd)
            val remoteIn = channel.inputStream
            val remoteOut = channel.outputStream
            channel.connect(10_000)

            val localIn = client.getInputStream()
            val localOut = client.getOutputStream()

            val t1 = Thread {
                try {
                    val buf = ByteArray(16384)
                    while (true) {
                        val n = localIn.read(buf)
                        if (n <= 0) break
                        remoteOut.write(buf, 0, n)
                        remoteOut.flush()
                    }
                } catch (_: Throwable) {
                } finally {
                    runCatching { remoteOut.close() }
                }
            }.apply { isDaemon = true; start() }

            val buf = ByteArray(16384)
            while (true) {
                val n = remoteIn.read(buf)
                if (n <= 0) break
                localOut.write(buf, 0, n)
                localOut.flush()
            }
            t1.join(500)
        } catch (_: Throwable) {
        } finally {
            runCatching { client.close() }
            runCatching { channel?.disconnect() }
        }
    }

    companion object {
        fun buildUnixSocketBridgeCommand(remoteSocketOverride: String): String {
            val escapedOverride = remoteSocketOverride.trim().replace("'", "'\\''")
            val resolveSock = if (escapedOverride.isNotEmpty()) {
                "SOCK='$escapedOverride'"
            } else {
                """
                if [ "$(uname -s)" = "Darwin" ]; then
                  SOCK="${'$'}HOME/Library/Application Support/kevin/host-helper/transcript-index.sock"
                else
                  SOCK="${'$'}{XDG_DATA_HOME:-${'$'}HOME/.local/share}/kevin/host-helper/transcript-index.sock"
                fi
                """.trimIndent()
            }
            return """
                $resolveSock
                if [ ! -S "${'$'}SOCK" ]; then exit 2; fi
                if [ -x /usr/bin/nc ]; then
                  exec /usr/bin/nc -U "${'$'}SOCK"
                elif command -v node >/dev/null 2>&1; then
                  exec node -e "const n=require('net'),s=n.connect(process.argv[1]);process.stdin.pipe(s);s.pipe(process.stdout);s.on('close',()=>process.exit(0));" "${'$'}SOCK"
                else
                  exec nc -U "${'$'}SOCK"
                fi
            """.trimIndent()
        }
    }
}

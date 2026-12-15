package dev.kevin.android.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties

data class HostKeyChallenge(
    val host: String,
    val port: Int,
    val keyType: String,
    val sha256Fingerprint: String,
    val previousFingerprint: String?,
)

data class GeneratedSshKeyPair(
    val privateKeyOpenSsh: String,
    val publicKeyLine: String,
    val fingerprint: String,
)

class HostKeyRejectedException(
    message: String,
    val challenge: HostKeyChallenge? = null,
) : SecurityException(message)

sealed interface TofuDecision {
    data class Accept(val fingerprint: String) : TofuDecision
    data class Reject(val challenge: HostKeyChallenge, val reason: String) : TofuDecision
}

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

    @Volatile
    var lastVerifiedFingerprint: String? = null
        private set

    val isConnected: Boolean
        get() = session?.isConnected == true

    /**
     * Actively probes the SSH transport with a keepalive packet so half-open TCP sockets
     * left behind after Android Doze / screen lock are detected and cleared immediately.
     */
    suspend fun isAlive(timeoutMs: Long = 3_000L): Boolean = withContext(Dispatchers.IO) {
        val current = session ?: return@withContext false
        if (!current.isConnected) return@withContext false
        val ok = withTimeoutOrNull(timeoutMs) {
            runCatching {
                current.sendKeepAliveMsg()
                true
            }.getOrDefault(false)
        } ?: false
        if (!ok && session === current) {
            disconnect()
        }
        ok
    }

    suspend fun connect(
        profile: HostProfile,
        knownFingerprint: String? = null,
        onHostKeyChallenge: (suspend (HostKeyChallenge) -> Boolean)? = null,
    ): String? = withContext(Dispatchers.IO) {
        disconnect()
        val jsch = JSch()
        val normalizedKnown = knownFingerprint?.trim()?.takeIf { it.isNotEmpty() }
        var verifiedFingerprint: String? = null
        var rejectedError: HostKeyRejectedException? = null

        jsch.hostKeyRepository = object : HostKeyRepository {
            override fun check(host: String?, key: ByteArray?): Int {
                if (key == null || key.isEmpty()) {
                    rejectedError = HostKeyRejectedException("Empty host key received from ${profile.host}:${profile.port}")
                    return HostKeyRepository.NOT_INCLUDED
                }
                val fp = formatSha256Fingerprint(key)
                val keyType = parseSshKeyType(key)
                val decision = evaluateTofuHostKey(
                    host = profile.host.trim(),
                    port = profile.port,
                    keyType = keyType,
                    fingerprint = fp,
                    knownFingerprint = normalizedKnown,
                    onChallenge = onHostKeyChallenge?.let { cb ->
                        { challenge -> runBlocking { cb(challenge) } }
                    },
                )
                return when (decision) {
                    is TofuDecision.Accept -> {
                        verifiedFingerprint = decision.fingerprint
                        HostKeyRepository.OK
                    }
                    is TofuDecision.Reject -> {
                        rejectedError = HostKeyRejectedException(decision.reason, decision.challenge)
                        if (normalizedKnown != null) {
                            HostKeyRepository.CHANGED
                        } else {
                            HostKeyRepository.NOT_INCLUDED
                        }
                    }
                }
            }

            override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
            override fun remove(host: String?, type: String?) = Unit
            override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
            override fun getKnownHostsRepositoryID(): String = "kevin-tofu"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        }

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
                override fun promptYesNo(message: String?): Boolean = false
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
            put("StrictHostKeyChecking", "yes")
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
        try {
            s.connect(15_000)
        } catch (t: Throwable) {
            rejectedError?.let { throw it }
            throw t
        }
        lastVerifiedFingerprint = verifiedFingerprint
        session = s
        verifiedFingerprint
    }

    fun disconnect() {
        val current = session
        session = null
        lastVerifiedFingerprint = null
        runCatching { current?.disconnect() }
    }

    suspend fun execOneShot(
        command: String,
        timeoutMs: Long = 10_000,
        stdinBytes: ByteArray? = null,
    ): ExecResult =
        withContext(Dispatchers.IO) {
            val s = session ?: error("SSH session not connected")
            val channel = s.openChannel("exec") as ChannelExec
            channel.setCommand(command)
            val stdoutBuf = ByteArrayOutputStream()
            val stderrBuf = ByteArrayOutputStream()
            val outStream = channel.inputStream
            val errStream = channel.errStream
            val stdinStream = if (stdinBytes != null) channel.outputStream else null
            val boundedTimeoutMs = timeoutMs.coerceIn(2_000L, 60_000L)
            channel.connect(boundedTimeoutMs.toInt().coerceAtMost(30_000))
            val writerThread = if (stdinBytes != null && stdinStream != null) {
                Thread {
                    try {
                        var offset = 0
                        val chunkSize = 16_384
                        while (offset < stdinBytes.size) {
                            val len = minOf(chunkSize, stdinBytes.size - offset)
                            stdinStream.write(stdinBytes, offset, len)
                            offset += len
                        }
                        stdinStream.flush()
                    } catch (_: Throwable) {
                    } finally {
                        runCatching { stdinStream.close() }
                    }
                }.apply { isDaemon = true; start() }
            } else {
                null
            }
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
                writerThread?.join(500)
                ExecResult(
                    exitCode = channel.exitStatus,
                    stdout = stdoutBuf.toString(Charsets.UTF_8.name()),
                    stderr = stderrBuf.toString(Charsets.UTF_8.name()),
                )
            } finally {
                runCatching { stdinStream?.close() }
                runCatching { channel.disconnect() }
            }
        }

    suspend fun uploadFileBytes(remoteFileName: String, bytes: ByteArray): String {
        val sanitized = sanitizeUploadFileName(remoteFileName)
        val remotePath = "/tmp/kevin-uploads/$sanitized"
        val base64Bytes = Base64.getEncoder().encode(bytes)
        val cmd = buildUploadFileCommand(remotePath)
        val res = execOneShot(cmd, timeoutMs = 30_000, stdinBytes = base64Bytes)
        if (res.exitCode != 0) {
            val detail = res.stderr.trim().ifBlank { res.stdout.trim() }
            error("Upload failed (exit ${res.exitCode}): $detail")
        }
        return remotePath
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

    /**
     * Idempotently installs [publicKeyLine] into `~/.ssh/authorized_keys` over the active
     * SSH session with strict `0700` / `0600` permissions, piping the key on stdin.
     */
    suspend fun installPublicKey(publicKeyLine: String) {
        val clean = publicKeyLine.trim()
        require(clean.startsWith("ssh-ed25519 ") || clean.startsWith("ssh-rsa ") || clean.startsWith("ecdsa-sha2-")) {
            "Invalid SSH public key format"
        }
        val cmd = """umask 077 && mkdir -p "${'$'}HOME/.ssh" && chmod 700 "${'$'}HOME/.ssh" && touch "${'$'}HOME/.ssh/authorized_keys" && chmod 600 "${'$'}HOME/.ssh/authorized_keys" && k=${'$'}(cat) && { grep -qxF -- "${'$'}k" "${'$'}HOME/.ssh/authorized_keys" || printf '%s\n' "${'$'}k" >> "${'$'}HOME/.ssh/authorized_keys"; }"""
        val res = execOneShot(cmd, timeoutMs = 15_000L, stdinBytes = clean.toByteArray(Charsets.UTF_8))
        if (res.exitCode != 0) {
            error("Failed to install public key: ${res.stderr.trim().ifBlank { "exit ${res.exitCode}" }}")
        }
    }

    /**
     * Opens an independent short-lived SSH handshake strictly requiring `publickey` auth
     * (never falling back to password) to prove macOS `sshd` accepts the new Ed25519 key
     * before the caller wipes the saved password from local storage.
     */
    suspend fun verifyPublicKeyAuth(
        profile: HostProfile,
        privateKeyOpenSsh: String,
        knownFingerprint: String?,
    ) = withContext(Dispatchers.IO) {
        val jsch = JSch()
        jsch.hostKeyRepository = object : HostKeyRepository {
            override fun check(host: String, key: ByteArray): Int {
                val fp = formatSha256Fingerprint(key)
                return if (knownFingerprint.isNullOrBlank() || knownFingerprint.equals(fp, ignoreCase = true)) {
                    HostKeyRepository.OK
                } else {
                    HostKeyRepository.CHANGED
                }
            }
            override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
            override fun remove(host: String?, type: String?) = Unit
            override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
            override fun getKnownHostsRepositoryID(): String = "kevin-verify-key"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        }
        jsch.addIdentity(
            "kevin-verify-${profile.id}",
            privateKeyOpenSsh.trim().toByteArray(Charsets.UTF_8),
            null,
            null,
        )
        val testSession = jsch.getSession(profile.username.trim(), profile.host.trim(), profile.port)
        val cfg = Properties().apply {
            put("StrictHostKeyChecking", "yes")
            put("PreferredAuthentications", "publickey")
            put("Compression", "none")
        }
        testSession.setConfig(cfg)
        try {
            testSession.connect(12_000)
        } finally {
            runCatching { testSession.disconnect() }
        }
    }

    companion object {
        /**
         * Generates a fresh ECDSA P-256 SSH keypair in-memory on Android so the private key never
         * touches Mac disk or clipboard. Supported natively across Android API 26+, JSch, and macOS sshd.
         */
        fun generateSshKeyPair(comment: String = "kevin-android"): GeneratedSshKeyPair {
            val jsch = JSch()
            val kp = KeyPair.genKeyPair(jsch, KeyPair.ECDSA, 256)
            try {
                val privOut = ByteArrayOutputStream()
                kp.writePrivateKey(privOut)
                val pubOut = ByteArrayOutputStream()
                kp.writePublicKey(pubOut, comment.trim().ifBlank { "kevin-android" })
                val fp = kp.fingerPrint ?: ""
                return GeneratedSshKeyPair(
                    privateKeyOpenSsh = privOut.toString(Charsets.UTF_8.name()).trim(),
                    publicKeyLine = pubOut.toString(Charsets.UTF_8.name()).trim(),
                    fingerprint = fp,
                )
            } finally {
                kp.dispose()
            }
        }

        fun formatSha256Fingerprint(rawKey: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(rawKey)
            val encoded = Base64.getEncoder().withoutPadding().encodeToString(digest)
            return "SHA256:$encoded"
        }

        fun parseSshKeyType(rawKey: ByteArray): String {
            if (rawKey.size < 4) return "unknown"
            val len = ((rawKey[0].toInt() and 0xFF) shl 24) or
                ((rawKey[1].toInt() and 0xFF) shl 16) or
                ((rawKey[2].toInt() and 0xFF) shl 8) or
                (rawKey[3].toInt() and 0xFF)
            if (len <= 0 || len > 128 || 4 + len > rawKey.size) return "unknown"
            return String(rawKey, 4, len, Charsets.US_ASCII)
        }

        fun evaluateTofuHostKey(
            host: String,
            port: Int,
            keyType: String,
            fingerprint: String,
            knownFingerprint: String?,
            onChallenge: ((HostKeyChallenge) -> Boolean)?,
        ): TofuDecision {
            val normalizedKnown = knownFingerprint?.trim()?.takeIf { it.isNotEmpty() }
            if (normalizedKnown != null && normalizedKnown == fingerprint) {
                return TofuDecision.Accept(fingerprint)
            }
            val challenge = HostKeyChallenge(
                host = host,
                port = port,
                keyType = keyType,
                sha256Fingerprint = fingerprint,
                previousFingerprint = normalizedKnown,
            )
            if (onChallenge == null) {
                return if (normalizedKnown == null) {
                    // Legacy caller: trust on first connect, reject on mismatch.
                    TofuDecision.Accept(fingerprint)
                } else {
                    TofuDecision.Reject(
                        challenge = challenge,
                        reason = "SSH host key changed for $host:$port (expected $normalizedKnown, got $fingerprint)",
                    )
                }
            }
            val trusted = runCatching { onChallenge(challenge) }.getOrDefault(false)
            return if (trusted) {
                TofuDecision.Accept(fingerprint)
            } else {
                val msg = if (normalizedKnown != null) {
                    "Changed SSH host key rejected for $host:$port"
                } else {
                    "SSH host key rejected for $host:$port"
                }
                TofuDecision.Reject(challenge = challenge, reason = msg)
            }
        }

        fun sanitizeUploadFileName(remoteFileName: String): String {
            val base = remoteFileName
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .trim()
            val cleaned = base
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trimStart('.')
                .take(120)
            return cleaned.ifBlank { "upload.bin" }
        }

        fun buildUploadFileCommand(remotePath: String): String =
            "mkdir -p /tmp/kevin-uploads && base64 -d > ${shellQuote(remotePath)}"

        fun shellQuote(value: String): String =
            "'" + value.replace("'", "'\\''") + "'"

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

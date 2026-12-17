package dev.kevin.android.ssh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

const val DEFAULT_FAST_EDGE_PORT: Int = 48219
const val DEFAULT_FAST_EDGE_TIMEOUT_MS: Int = 2_500

private const val COMPRESS_MIN_BYTES = 512
private const val MAX_INFLATED_FRAME_BYTES = 4 * 1024 * 1024
private const val FRAME_TAG_RAW: Byte = 0x00
private const val FRAME_TAG_DEFLATE: Byte = 0x01
private const val FRAME_TAG_STREAM_DEFLATE: Byte = 0x02

private val fastEdgeJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

/**
 * Persisted Noise IK endpoint descriptor learned automatically from a Mac host over SSH.
 */
data class FastEdgePeer(
    val port: Int,
    val serverPublicKeyBase64: String,
) {
    fun serverPublicKeyBytesOrNull(): ByteArray? {
        if (port !in 1..65535) return null
        val decoded = runCatching {
            Base64.getDecoder().decode(serverPublicKeyBase64.trim())
        }.getOrNull() ?: return null
        return decoded.takeIf { it.size == 32 }
    }
}

/**
 * Builds the SSH one-shot `/bin/sh` script that registers [devicePublicKeyBase64] in
 * `~/Library/Application Support/kevin/host-helper/fast-edge-clients.json` (0600)
 * and prints `fast-edge.json` (`{"port":..., "public_key":...}`) to stdout.
 *
 * Exact equivalent of `FastEdgeAutoPairer.pairingScript` in `FastEdgeStore.swift`.
 */
fun buildAutoPairScript(devicePublicKeyBase64: String): String {
    val quotedPub = "'" + devicePublicKeyBase64.replace("'", "'\\''") + "'"
    val py = """
        import json, os, sys, time
        pub = sys.argv[1]
        root = os.path.expanduser("~/Library/Application Support/kevin/host-helper")
        if not os.path.isdir(root):
            raise SystemExit(0)
        clients_path = os.path.join(root, "fast-edge-clients.json")
        try:
            with open(clients_path, "r", encoding="utf-8") as f:
                data = json.load(f)
            clients = data.get("clients") if isinstance(data.get("clients"), list) else []
        except Exception:
            clients = []
        existing = {c.get("public_key") if isinstance(c, dict) else c for c in clients}
        if pub not in existing:
            clients.append({"public_key": pub, "added_at": int(time.time() * 1000)})
            tmp = clients_path + ".tmp." + str(os.getpid())
            fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            try:
                os.write(fd, (json.dumps({"v": 1, "clients": clients}, indent=2) + "\n").encode("utf-8"))
            finally:
                os.close(fd)
            os.replace(tmp, clients_path)
        desc_path = os.path.join(root, "fast-edge.json")
        if not os.path.isfile(desc_path):
            raise SystemExit(0)
        with open(desc_path, "r", encoding="utf-8") as f:
            desc = json.load(f)
        sys.stdout.write(json.dumps(desc))
    """.trimIndent()
    val quotedPy = "'" + py.replace("'", "'\\''") + "'"
    return """
        p=
        for c in '/opt/homebrew/bin/python3' '/usr/local/bin/python3'; do
        if [ -x "${'$'}c" ]; then p=${'$'}c; break; fi
        done
        if [ -z "${'$'}p" ] && /usr/bin/xcode-select -p >/dev/null 2>&1 && [ -x '/usr/bin/python3' ]; then
        p='/usr/bin/python3'
        fi
        [ -n "${'$'}p" ] || exit 0
        "${'$'}p" -I -c $quotedPy $quotedPub
    """.trimIndent()
}

/**
 * Parses stdout emitted by [buildAutoPairScript] into a validated [FastEdgePeer].
 */
fun parsePairResponse(stdout: String): FastEdgePeer? {
    val trimmed = stdout.trim()
    if (trimmed.isEmpty()) return null
    val obj = runCatching { fastEdgeJson.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return null
    val port = obj["port"]?.jsonPrimitive?.intOrNull ?: return null
    val pubB64 = obj["public_key"]?.jsonPrimitive?.contentOrNull?.trim() ?: return null
    val peer = FastEdgePeer(port = port, serverPublicKeyBase64 = pubB64)
    return peer.takeIf { it.serverPublicKeyBytesOrNull() != null }
}

/**
 * Persistent raw-deflate (RFC 1951, 32 KB sliding window) inflater for `0x02`
 * `Z_SYNC_FLUSH` S->C frames, matching `CmuxFastEdgeChannel.StreamInflater`.
 */
internal class FastEdgeStreamInflater : Closeable {
    private val inflater = Inflater(/* nowrap = */ true)
    private var closed = false

    fun inflateChunk(compressed: ByteArray, maxBytes: Int = MAX_INFLATED_FRAME_BYTES): ByteArray {
        check(!closed) { "StreamInflater is closed" }
        if (compressed.isEmpty()) return ByteArray(0)
        inflater.setInput(compressed, 0, compressed.size)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        try {
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    if (out.size() + n > maxBytes) {
                        throw IOException("Fast-edge stream frame exceeded $maxBytes byte limit")
                    }
                    out.write(buf, 0, n)
                    if (n == buf.size) continue
                }
                if (inflater.needsInput() || inflater.finished()) {
                    break
                }
                if (inflater.needsDictionary()) {
                    throw IOException("Fast-edge stream inflater unexpectedly requested a dictionary")
                }
                if (n == 0) {
                    throw IOException("Fast-edge stream decompression stalled")
                }
            }
        } catch (e: DataFormatException) {
            throw IOException("Fast-edge stream decompression failed: ${e.message}", e)
        }
        return out.toByteArray()
    }

    override fun close() {
        if (!closed) {
            closed = true
            inflater.end()
        }
    }
}

/**
 * Wire-compatible Noise IK (`Noise_IK_25519_ChaChaPoly_SHA256`) TCP fast-edge session
 * speaking the `plugin/helper/kevind/noise-edge.js` protocol to Mac Host Helper (`48219`).
 */
class FastEdgeSession private constructor(
    private val socket: Socket,
    private val input: InputStream,
    private val output: OutputStream,
    private val txCipher: NoiseIK.CipherState,
    private val rxCipher: NoiseIK.CipherState,
    private val frameDecoder: NoiseIK.LengthFrameDecoder,
    private val streamInflater: FastEdgeStreamInflater?,
    val compressEnabled: Boolean,
    val streamDeflateEnabled: Boolean,
    val scriptCached: Boolean,
    handshakeHash: ByteArray,
    initialPlaintext: ByteArray,
) : Closeable {

    val handshakeHash: ByteArray = handshakeHash.copyOf()

    private val txLock = Any()
    private val rxLock = Any()

    @Volatile
    private var closed = false
    private var rxEof = false

    private var pendingBytes = initialPlaintext.copyOf()
    private var pendingOffset = 0

    val isClosed: Boolean
        get() = closed || socket.isClosed

    /**
     * Reads one UTF-8 NDJSON line (delimited by `\n`, stripping optional `\r`),
     * decrypting and inflating inbound Noise frames transparently. Returns `null` on EOF.
     */
    fun readLine(): String? {
        synchronized(rxLock) {
            while (true) {
                val nlIndex = findNewline(pendingBytes, pendingOffset)
                if (nlIndex >= 0) {
                    val end = if (nlIndex > pendingOffset && pendingBytes[nlIndex - 1] == '\r'.code.toByte()) {
                        nlIndex - 1
                    } else {
                        nlIndex
                    }
                    val line = String(pendingBytes, pendingOffset, end - pendingOffset, Charsets.UTF_8)
                    advancePending(nlIndex + 1)
                    return line
                }

                if (rxEof || closed) {
                    if (pendingOffset < pendingBytes.size) {
                        val end = if (pendingBytes[pendingBytes.size - 1] == '\r'.code.toByte()) {
                            pendingBytes.size - 1
                        } else {
                            pendingBytes.size
                        }
                        val tail = String(pendingBytes, pendingOffset, end - pendingOffset, Charsets.UTF_8)
                        pendingBytes = ByteArray(0)
                        pendingOffset = 0
                        return tail
                    }
                    return null
                }

                val filled = readNextEncryptedFramesIntoPending()
                if (!filled) {
                    rxEof = true
                }
            }
        }
    }

    /**
     * Reads the next decrypted transport payload chunk, or `null` on EOF.
     */
    fun read(): ByteArray? {
        synchronized(rxLock) {
            while (pendingOffset >= pendingBytes.size) {
                if (rxEof || closed) return null
                if (!readNextEncryptedFramesIntoPending()) {
                    rxEof = true
                    return null
                }
            }
            val out = pendingBytes.copyOfRange(pendingOffset, pendingBytes.size)
            pendingBytes = ByteArray(0)
            pendingOffset = 0
            return out
        }
    }

    /**
     * Sends a single NDJSON line (appending `\n` if omitted), encrypting and compressing
     * according to the negotiated handshake parameters.
     */
    fun writeLine(line: String) {
        val terminated = if (line.endsWith("\n")) line else "$line\n"
        write(terminated.toByteArray(Charsets.UTF_8))
    }

    /**
     * Encrypts and writes raw bytes as a single Noise transport frame.
     */
    fun write(data: ByteArray) {
        if (data.isEmpty()) return
        synchronized(txLock) {
            if (closed) throw IOException("Fast-edge session is closed")
            val payload = CmuxFastEdgeClient.encodeTransportPayload(data, compressEnabled)
            val ct = try {
                txCipher.encrypt(payload)
            } catch (e: NoiseException) {
                throw IOException("Fast-edge encryption failed: ${e.message}", e)
            }
            val framed = try {
                NoiseIK.encodeFrame(ct)
            } catch (e: NoiseException) {
                throw IOException("Fast-edge framing failed: ${e.message}", e)
            }
            output.write(framed)
            output.flush()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { socket.close() }
        synchronized(rxLock) {
            runCatching { streamInflater?.close() }
        }
    }

    private fun readNextEncryptedFramesIntoPending(): Boolean {
        val chunkBuf = ByteArray(64 * 1024)
        while (!closed) {
            val n = try {
                input.read(chunkBuf)
            } catch (e: IOException) {
                if (closed) return false
                throw e
            }
            if (n < 0) return false
            if (n == 0) continue

            val frames = try {
                frameDecoder.push(chunkBuf.copyOfRange(0, n))
            } catch (e: NoiseException) {
                throw IOException("Fast-edge frame decode failed: ${e.message}", e)
            }
            if (frames.isEmpty()) continue

            for (frame in frames) {
                val plain = try {
                    rxCipher.decrypt(frame)
                } catch (e: NoiseException) {
                    throw IOException("Fast-edge decryption failed: ${e.message}", e)
                }
                val decoded = CmuxFastEdgeClient.decodeTransportPayload(
                    plain,
                    compressEnabled = compressEnabled,
                    streamInflater = streamInflater,
                )
                appendPending(decoded)
            }
            return true
        }
        return false
    }

    private fun findNewline(buf: ByteArray, start: Int): Int {
        val nl = '\n'.code.toByte()
        for (i in start until buf.size) {
            if (buf[i] == nl) return i
        }
        return -1
    }

    private fun appendPending(data: ByteArray) {
        if (data.isEmpty()) return
        if (pendingOffset >= pendingBytes.size) {
            pendingBytes = data.copyOf()
            pendingOffset = 0
            return
        }
        val unread = pendingBytes.size - pendingOffset
        val combined = ByteArray(unread + data.size)
        pendingBytes.copyInto(combined, destinationOffset = 0, startIndex = pendingOffset, endIndex = pendingBytes.size)
        data.copyInto(combined, destinationOffset = unread)
        pendingBytes = combined
        pendingOffset = 0
    }

    private fun advancePending(newOffset: Int) {
        if (newOffset >= pendingBytes.size) {
            pendingBytes = ByteArray(0)
            pendingOffset = 0
        } else {
            pendingOffset = newOffset
        }
    }

    companion object {
        fun connect(
            host: String,
            peer: FastEdgePeer,
            clientId: String,
            deviceKeyPair: NoiseIK.KeyPair,
            scriptHash: String? = null,
            hostLoopPythonSource: String? = null,
            compressedScriptBase64: String? = null,
            timeoutMs: Int = DEFAULT_FAST_EDGE_TIMEOUT_MS,
            readTimeoutMs: Int = 0,
            compress: Boolean = true,
            compressStream: Boolean = true,
            nowMs: () -> Long = { System.currentTimeMillis() },
            ephemeralKeyPair: NoiseIK.KeyPair? = null,
        ): FastEdgeSession {
            val serverPub = peer.serverPublicKeyBytesOrNull()
                ?: throw IllegalArgumentException("Invalid FastEdgePeer: port=${peer.port}")
            val resolvedHash = scriptHash
                ?: hostLoopPythonSource?.let { CmuxFastEdgeClient.programHash(it) }
                ?: throw IllegalArgumentException("Either scriptHash or hostLoopPythonSource must be provided")

            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.keepAlive = true
                val boundedTimeout = timeoutMs.coerceAtLeast(100)
                socket.connect(InetSocketAddress(host, peer.port), boundedTimeout)
                socket.soTimeout = boundedTimeout

                val input = socket.getInputStream()
                val output = socket.getOutputStream()

                val initiator = NoiseIK.Initiator(
                    localStatic = deviceKeyPair,
                    remoteStaticPub = serverPub,
                    ephemeral = ephemeralKeyPair,
                )
                val reqJson = buildJsonObject {
                    put("v", 1)
                    put("client", clientId)
                    put("ts", nowMs())
                    put("script_hash", resolvedHash)
                    put("compress", compress)
                    put("compress_stream", compress && compressStream)
                }.toString()

                val msg1 = initiator.writeMessage1(reqJson.toByteArray(Charsets.UTF_8))
                output.write(NoiseIK.encodeFrame(msg1))
                output.flush()

                val decoder = NoiseIK.LengthFrameDecoder()
                val readBuf = ByteArray(16 * 1024)
                var msg2Frame: ByteArray? = null
                val extraFrames = ArrayList<ByteArray>()
                val handshakeDeadlineNs = System.nanoTime() + boundedTimeout.toLong() * 1_000_000L

                while (msg2Frame == null) {
                    val remainingMs = ((handshakeDeadlineNs - System.nanoTime()) / 1_000_000L).toInt()
                    if (remainingMs <= 0) {
                        throw IOException("Fast-edge handshake timed out")
                    }
                    socket.soTimeout = remainingMs
                    val n = input.read(readBuf)
                    if (n < 0) {
                        throw EOFException("Fast-edge connection closed during handshake")
                    }
                    if (n == 0) continue
                    val frames = decoder.push(readBuf.copyOfRange(0, n))
                    if (frames.isNotEmpty()) {
                        msg2Frame = frames[0]
                        for (i in 1 until frames.size) {
                            extraFrames.add(frames[i])
                        }
                    }
                }

                val hsResult = initiator.readMessage2(msg2Frame)
                val ackText = hsResult.payload.toString(Charsets.UTF_8)
                val ackObj = fastEdgeJson.parseToJsonElement(ackText).jsonObject
                val ackVersion = ackObj["v"]?.jsonPrimitive?.intOrNull
                val ackOk = ackObj["ok"]?.jsonPrimitive?.booleanOrNull == true
                if (ackVersion != 1 || !ackOk) {
                    throw IOException("Fast-edge handshake refused: $ackText")
                }

                val scriptCached = ackObj["script_cached"]?.jsonPrimitive?.booleanOrNull ?: false
                val negotiatedCompress = ackObj["compress"]?.jsonPrimitive?.booleanOrNull ?: false
                val negotiatedStreamDeflate =
                    negotiatedCompress && (ackObj["compress_stream"]?.jsonPrimitive?.booleanOrNull ?: false)

                val streamInflater = if (negotiatedStreamDeflate) FastEdgeStreamInflater() else null
                try {
                    if (!scriptCached) {
                        val b64Payload = compressedScriptBase64
                            ?: hostLoopPythonSource?.let { CmuxFastEdgeClient.compressProgramBase64(it) + "\n" }
                            ?: throw IOException("Server requested uncached script ($resolvedHash) but no script source was provided")
                        val encoded = CmuxFastEdgeClient.encodeTransportPayload(
                            b64Payload.toByteArray(Charsets.UTF_8),
                            compressEnabled = negotiatedCompress,
                        )
                        val ct = hsResult.txCipher.encrypt(encoded)
                        output.write(NoiseIK.encodeFrame(ct))
                        output.flush()
                    }

                    val initialPlain = ByteArrayOutputStream()
                    for (extra in extraFrames) {
                        val decrypted = hsResult.rxCipher.decrypt(extra)
                        val decoded = CmuxFastEdgeClient.decodeTransportPayload(
                            decrypted,
                            compressEnabled = negotiatedCompress,
                            streamInflater = streamInflater,
                        )
                        initialPlain.write(decoded)
                    }

                    socket.soTimeout = readTimeoutMs.coerceAtLeast(0)

                    return FastEdgeSession(
                        socket = socket,
                        input = input,
                        output = output,
                        txCipher = hsResult.txCipher,
                        rxCipher = hsResult.rxCipher,
                        frameDecoder = decoder,
                        streamInflater = streamInflater,
                        compressEnabled = negotiatedCompress,
                        streamDeflateEnabled = negotiatedStreamDeflate,
                        scriptCached = scriptCached,
                        handshakeHash = hsResult.handshakeHash,
                        initialPlaintext = initialPlain.toByteArray(),
                    )
                } catch (t: Throwable) {
                    runCatching { streamInflater?.close() }
                    throw t
                }
            } catch (t: Throwable) {
                runCatching { socket.close() }
                throw t
            }
        }

        suspend fun connectAsync(
            host: String,
            peer: FastEdgePeer,
            clientId: String,
            deviceKeyPair: NoiseIK.KeyPair,
            scriptHash: String? = null,
            hostLoopPythonSource: String? = null,
            compressedScriptBase64: String? = null,
            timeoutMs: Int = DEFAULT_FAST_EDGE_TIMEOUT_MS,
            readTimeoutMs: Int = 0,
            compress: Boolean = true,
            compressStream: Boolean = true,
        ): FastEdgeSession = withContext(Dispatchers.IO) {
            connect(
                host = host,
                peer = peer,
                clientId = clientId,
                deviceKeyPair = deviceKeyPair,
                scriptHash = scriptHash,
                hostLoopPythonSource = hostLoopPythonSource,
                compressedScriptBase64 = compressedScriptBase64,
                timeoutMs = timeoutMs,
                readTimeoutMs = readTimeoutMs,
                compress = compress,
                compressStream = compressStream,
            )
        }
    }
}

/**
 * Shared transport encoding/decoding and script hashing helpers for Kevin Fast-Edge.
 */
object CmuxFastEdgeClient {
    fun buildAutoPairScript(devicePublicKeyBase64: String): String =
        dev.kevin.android.ssh.buildAutoPairScript(devicePublicKeyBase64)

    fun parsePairResponse(stdout: String): FastEdgePeer? =
        dev.kevin.android.ssh.parsePairResponse(stdout)

    fun programHash(pythonProgram: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(pythonProgram.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    fun compressProgramBase64(pythonProgram: String): String {
        val raw = pythonProgram.toByteArray(Charsets.UTF_8)
        val deflater = Deflater(Deflater.BEST_COMPRESSION, /* nowrap = */ true)
        return try {
            deflater.setInput(raw)
            deflater.finish()
            val out = ByteArrayOutputStream(raw.size / 3 + 64)
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            Base64.getEncoder().encodeToString(out.toByteArray())
        } finally {
            deflater.end()
        }
    }

    internal fun encodeTransportPayload(data: ByteArray, compressEnabled: Boolean): ByteArray {
        if (!compressEnabled) return data
        if (data.size >= COMPRESS_MIN_BYTES) {
            val deflated = deflateRaw(data, level = Deflater.BEST_SPEED)
            if (deflated.size + 1 < data.size) {
                val out = ByteArray(1 + deflated.size)
                out[0] = FRAME_TAG_DEFLATE
                deflated.copyInto(out, destinationOffset = 1)
                return out
            }
        }
        val out = ByteArray(1 + data.size)
        out[0] = FRAME_TAG_RAW
        data.copyInto(out, destinationOffset = 1)
        return out
    }

    internal fun decodeTransportPayload(
        plain: ByteArray,
        compressEnabled: Boolean,
        streamInflater: FastEdgeStreamInflater? = null,
    ): ByteArray {
        if (!compressEnabled) return plain
        if (plain.isEmpty()) throw IOException("Empty fast-edge transport frame")
        val tag = plain[0]
        val body = plain.copyOfRange(1, plain.size)
        return when (tag) {
            FRAME_TAG_RAW -> body
            FRAME_TAG_DEFLATE -> inflateRawBounded(body, MAX_INFLATED_FRAME_BYTES)
            FRAME_TAG_STREAM_DEFLATE -> {
                val inflater = streamInflater
                    ?: throw IOException("Unexpected fast-edge stream-deflate frame (0x02) without stream inflater")
                inflater.inflateChunk(body, MAX_INFLATED_FRAME_BYTES)
            }
            else -> throw IOException("Unknown fast-edge transport frame tag: 0x%02x".format(tag))
        }
    }

    private fun deflateRaw(data: ByteArray, level: Int): ByteArray {
        val deflater = Deflater(level, /* nowrap = */ true)
        return try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(data.size / 2 + 32)
            val buf = ByteArray(8192)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflateRawBounded(compressed: ByteArray, maxBytes: Int): ByteArray {
        val inflater = Inflater(/* nowrap = */ true)
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    if (out.size() + n > maxBytes) {
                        throw IOException("Fast-edge frame exceeded $maxBytes byte limit")
                    }
                    out.write(buf, 0, n)
                    if (n == buf.size) continue
                }
                if (inflater.needsInput() || inflater.finished()) {
                    break
                }
                if (inflater.needsDictionary()) {
                    throw IOException("Fast-edge decompression unexpectedly requested a dictionary")
                }
                if (n == 0) {
                    throw IOException("Fast-edge decompression stalled")
                }
            }
            out.toByteArray()
        } catch (e: DataFormatException) {
            throw IOException("Fast-edge decompression failed: ${e.message}", e)
        } finally {
            inflater.end()
        }
    }
}

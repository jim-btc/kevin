package dev.kevin.android

import dev.kevin.android.ssh.CmuxFastEdgeClient
import dev.kevin.android.ssh.DEFAULT_FAST_EDGE_PORT
import dev.kevin.android.ssh.FastEdgePeer
import dev.kevin.android.ssh.FastEdgeSession
import dev.kevin.android.ssh.NoiseException
import dev.kevin.android.ssh.NoiseIK
import dev.kevin.android.ssh.buildAutoPairScript
import dev.kevin.android.ssh.parsePairResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.Executors
import java.util.zip.Deflater
import java.util.zip.Inflater

class NoiseIKAndFastEdgeTest {

    // Exact test vectors from plugin/test-vectors/noise-ik-v1.json
    private val initiatorStaticPrivHex = "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"
    private val initiatorStaticPubHex = "07a37cbc142093c8b755dc1b10e86cb426374ad16aa853ed0bdfc0b2b86d1c7c"
    private val initiatorEphemeralPrivHex = "2122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f40"
    private val responderStaticPrivHex = "4142434445464748494a4b4c4d4e4f505152535455565758595a5b5c5d5e5f60"
    private val responderStaticPubHex = "64b101b1d0be5a8704bd078f9895001fc03e8e9f9522f188dd128d9846d48466"
    private val responderEphemeralPrivHex = "6162636465666768696a6b6c6d6e6f707172737475767778797a7b7c7d7e7f80"

    private val msg1Plaintext = """{"v":1,"client":"test-client","ts":1797276000000}"""
    private val msg1CiphertextHex =
        "5869aff450549732cbaaed5e5df9b30a6da31cb0e5742bad5ad4a1a768f1a67b" +
            "46a29af5ec4483a759c3537de9d8be0e9de3f950dcde27a868221e1ede553a69" +
            "6168c0ed17c2027165dadfccdcc8cc24c1b737826c3ba5c43579d95c5d1251d5" +
            "cb82cf246828d2cd7adfb42f9cb87ad5c6f15793ffa503cb32fce20297d4733d" +
            "ac7391544c5166f7fe67554af0f01caacb"

    private val msg2Plaintext = """{"v":1,"ok":true}"""
    private val msg2CiphertextHex =
        "244fe3b963e899dd295baffce248d3530f3a9a7479ba063002680ebfe7adad49" +
            "5c31a39352203f4bef5439e0c55e2cb97a086c2c8d9e3e54854b6494e7e2087741"

    private val handshakeHashHex = "7e46b067ef11c91659a97c70afa2f6b36e8e72212b7060f493fdfad62452d219"

    private val s2cFrame0Plaintext = "{\"t\":\"connected\",\"gen\":1}\n"
    private val s2cFrame0CiphertextHex =
        "a332332487ddeee1f9c83e2506cba634d3f26181caef91ee162fd40e93da4ae53344d379a8cdcf73b69e"

    private val c2sFrame0Plaintext = "{\"cmd\":\"ping\"}\n"
    private val c2sFrame0CiphertextHex =
        "f8f56a9a9b5232b1f3420dcb1ef85c0cdea6b71003fbcf3dae39deccb7cedb"

    @Test
    fun x25519DerivesExactNoiseStaticPublicKeys() {
        val initPub = NoiseIK.publicKeyFromPrivate(hexToBytes(initiatorStaticPrivHex))
        val respPub = NoiseIK.publicKeyFromPrivate(hexToBytes(responderStaticPrivHex))

        assertEquals(initiatorStaticPubHex, initPub.toHex())
        assertEquals(responderStaticPubHex, respPub.toHex())
    }

    @Test
    fun rfc7748DiffieHellmanVectorAndLowOrderPointRejection() {
        val alicePriv = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val alicePub = NoiseIK.publicKeyFromPrivate(alicePriv)
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", alicePub.toHex())

        val bobPriv = hexToBytes("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val bobPub = NoiseIK.publicKeyFromPrivate(bobPriv)
        assertEquals("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f", bobPub.toHex())

        val sharedAB = NoiseIK.dh(alicePriv, bobPub)
        val sharedBA = NoiseIK.dh(bobPriv, alicePub)
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", sharedAB.toHex())
        assertArrayEquals(sharedAB, sharedBA)

        val ex = assertThrows(NoiseException::class.java) {
            NoiseIK.dh(alicePriv, ByteArray(32))
        }
        assertEquals("invalid_dh", ex.code)
    }

    @Test
    fun rfc8439ChaCha20Poly1305AeadVectorAndTamperRejection() {
        val key = hexToBytes("808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f")
        val nonce = hexToBytes("070000004041424344454647")
        val aad = hexToBytes("50515253c0c1c2c3c4c5c6c7")
        val plaintext = ("Ladies and Gentlemen of the class of '99: " +
            "If I could offer you only one tip for the future, sunscreen would be it.")
            .toByteArray(Charsets.US_ASCII)

        val expectedCtAndTag = hexToBytes(
            "d31a8d34648e60db7b86afbc53ef7ec2" +
                "a4aded51296e08fea9e2b5a736ee62d6" +
                "3dbea45e8ca9671282fafb69da92728b" +
                "1a71de0a9e060b2905d6a5b67ecd3b36" +
                "92ddbd7f2d778b8c9803aee328091b58" +
                "fab324e4fad675945585808b4831d7bc" +
                "3ff4def08e4b7a9de576d26586cec64b" +
                "6116" +
                "1ae10b594f09e26a7e902ecbd0600691",
        )

        val actual = NoiseIK.chacha20Poly1305Encrypt(key, nonce, plaintext, aad)
        assertArrayEquals(expectedCtAndTag, actual)

        val decrypted = NoiseIK.chacha20Poly1305Decrypt(key, nonce, actual, aad)
        assertArrayEquals(plaintext, decrypted)

        // Failed decrypt must throw and CipherState must not advance nonce
        val cs = NoiseIK.CipherState(key)
        val ct0 = cs.encrypt(plaintext)
        val rx = NoiseIK.CipherState(key)
        val tampered = ct0.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
        assertThrows(NoiseException::class.java) { rx.decrypt(tampered) }
        // Still decrypts frame 0 cleanly because failed decrypt did not consume nonce 0
        assertArrayEquals(plaintext, rx.decrypt(ct0))
    }

    @Test
    fun noiseIkVectorsMatchUpstreamJsonByteForByte() {
        val initStatic = NoiseIK.KeyPair.fromPrivateKey(hexToBytes(initiatorStaticPrivHex))
        val initEphemeral = NoiseIK.KeyPair.fromPrivateKey(hexToBytes(initiatorEphemeralPrivHex))
        val respStatic = NoiseIK.KeyPair.fromPrivateKey(hexToBytes(responderStaticPrivHex))
        val respEphemeral = NoiseIK.KeyPair.fromPrivateKey(hexToBytes(responderEphemeralPrivHex))

        val initiator = NoiseIK.Initiator(
            localStatic = initStatic,
            remoteStaticPub = respStatic.publicKey,
            ephemeral = initEphemeral,
        )
        val responder = NoiseIK.Responder(
            localStatic = respStatic,
            ephemeral = respEphemeral,
        )

        val msg1 = initiator.writeMessage1(msg1Plaintext.toByteArray(Charsets.UTF_8))
        assertEquals(msg1CiphertextHex, msg1.toHex())

        val rMsg1 = responder.readMessage1(msg1) { pub ->
            NoiseIK.constantTimeEquals(pub, initStatic.publicKey)
        }
        assertEquals(msg1Plaintext, rMsg1.payload.toString(Charsets.UTF_8))
        assertArrayEquals(initStatic.publicKey, rMsg1.remoteStaticPub)

        val rMsg2 = responder.writeMessage2(msg2Plaintext.toByteArray(Charsets.UTF_8))
        assertEquals(msg2CiphertextHex, rMsg2.message.toHex())
        assertEquals(handshakeHashHex, rMsg2.handshakeHash.toHex())

        val iRes = initiator.readMessage2(rMsg2.message)
        assertEquals(msg2Plaintext, iRes.payload.toString(Charsets.UTF_8))
        assertEquals(handshakeHashHex, iRes.handshakeHash.toHex())

        // S -> C frame 0
        val s2cCt = rMsg2.txCipher.encrypt(s2cFrame0Plaintext.toByteArray(Charsets.UTF_8))
        assertEquals(s2cFrame0CiphertextHex, s2cCt.toHex())
        val s2cPt = iRes.rxCipher.decrypt(hexToBytes(s2cFrame0CiphertextHex))
        assertEquals(s2cFrame0Plaintext, s2cPt.toString(Charsets.UTF_8))

        // C -> S frame 0
        val c2sCt = iRes.txCipher.encrypt(c2sFrame0Plaintext.toByteArray(Charsets.UTF_8))
        assertEquals(c2sFrame0CiphertextHex, c2sCt.toHex())
        val c2sPt = rMsg2.rxCipher.decrypt(hexToBytes(c2sFrame0CiphertextHex))
        assertEquals(c2sFrame0Plaintext, c2sPt.toString(Charsets.UTF_8))
    }

    @Test
    fun lengthFrameDecoderHandlesFragmentationAndBounds() {
        val f1 = NoiseIK.encodeFrame("hello".toByteArray())
        val f2 = NoiseIK.encodeFrame("world!".toByteArray())
        val combined = f1 + f2

        val decoder = NoiseIK.LengthFrameDecoder(maxBytes = 1024)
        val decoded = ArrayList<ByteArray>()
        // Feed 1 byte at a time
        for (i in combined.indices) {
            decoded.addAll(decoder.push(byteArrayOf(combined[i])))
        }
        assertEquals(2, decoded.size)
        assertEquals("hello", decoded[0].toString(Charsets.UTF_8))
        assertEquals("world!", decoded[1].toString(Charsets.UTF_8))

        val hugeHeader = byteArrayOf(0x01, 0x00, 0x00, 0x00) // 16 MiB + 0
        val strictDecoder = NoiseIK.LengthFrameDecoder(maxBytes = 1024)
        val ex = assertThrows(NoiseException::class.java) {
            strictDecoder.push(hugeHeader)
        }
        assertEquals("frame_too_large", ex.code)
    }

    @Test
    fun autoPairScriptAndParsePairResponseMatchFastEdgeStore() {
        val pubB64 = Base64.getEncoder().encodeToString(hexToBytes(initiatorStaticPubHex))
        val script = buildAutoPairScript(pubB64)
        assertTrue(script.contains("fast-edge-clients.json"))
        assertTrue(script.contains("fast-edge.json"))
        assertTrue(script.contains("0o600"))
        assertTrue(script.contains("/opt/homebrew/bin/python3"))

        // Quotes inside pub string are shell-escaped safely
        val trickyScript = buildAutoPairScript("abc'def")
        assertTrue(trickyScript.contains("'abc'\\''def'"))

        val serverPubB64 = Base64.getEncoder().encodeToString(hexToBytes(responderStaticPubHex))
        val parsed = parsePairResponse("""  {"v": 1, "port": 48219, "public_key": "$serverPubB64"}  """)
        assertEquals(FastEdgePeer(port = DEFAULT_FAST_EDGE_PORT, serverPublicKeyBase64 = serverPubB64), parsed)
        assertArrayEquals(hexToBytes(responderStaticPubHex), parsed!!.serverPublicKeyBytesOrNull())

        assertNull(parsePairResponse(""))
        assertNull(parsePairResponse("""{"port": 0, "public_key": "$serverPubB64"}"""))
        assertNull(parsePairResponse("""{"port": 70000, "public_key": "$serverPubB64"}"""))
        assertNull(parsePairResponse("""{"port": 48219, "public_key": "not-valid-base64!"}"""))
        assertNull(
            parsePairResponse(
                """{"port": 48219, "public_key": "${Base64.getEncoder().encodeToString(ByteArray(31))}"}""",
            ),
        )
    }

    @Test
    fun fastEdgeSessionStreamsRawPerFrameAndSyncFlushDeflateOverTcp() {
        val clientStatic = NoiseIK.KeyPair.generate()
        val serverStatic = NoiseIK.KeyPair.generate()
        val serverPubB64 = Base64.getEncoder().encodeToString(serverStatic.publicKey)
        val pythonSource = "def main(args):\n    print('hello from fast edge')\n    return 0\n"
        val expectedHash = CmuxFastEdgeClient.programHash(pythonSource)
        assertEquals(16, expectedHash.length)

        val serverSocket = ServerSocket(0)
        val executor = Executors.newSingleThreadExecutor()
        val serverErrors = ArrayList<Throwable>()

        val serverFuture = executor.submit {
            try {
                serverSocket.accept().use { sock ->
                    sock.tcpNoDelay = true
                    val input = sock.getInputStream()
                    val output = sock.getOutputStream()
                    val decoder = NoiseIK.LengthFrameDecoder()
                    val buf = ByteArray(16 * 1024)

                    // 1. Read msg1
                    var msg1Frame: ByteArray? = null
                    while (msg1Frame == null) {
                        val n = input.read(buf)
                        assertTrue(n > 0)
                        msg1Frame = decoder.push(buf.copyOfRange(0, n)).firstOrNull()
                    }
                    val responder = NoiseIK.Responder(localStatic = serverStatic)
                    val m1 = responder.readMessage1(msg1Frame) { pub ->
                        NoiseIK.constantTimeEquals(pub, clientStatic.publicKey)
                    }
                    val reqObj = Json.parseToJsonElement(m1.payload.toString(Charsets.UTF_8)).jsonObject
                    assertEquals("android-test", reqObj["client"]?.jsonPrimitive?.content)
                    assertEquals(expectedHash, reqObj["script_hash"]?.jsonPrimitive?.content)
                    assertEquals(true, reqObj["compress"]?.jsonPrimitive?.booleanOrNull)
                    assertEquals(true, reqObj["compress_stream"]?.jsonPrimitive?.booleanOrNull)

                    // 2. Reply msg2 with script_cached = false
                    val ack = """{"v":1,"ok":true,"script_cached":false,"compress":true,"compress_stream":true}"""
                    val m2 = responder.writeMessage2(ack.toByteArray(Charsets.UTF_8))
                    output.write(NoiseIK.encodeFrame(m2.message))
                    output.flush()

                    // 3. Receive frame #0 (compressed script base64)
                    var scriptFrame: ByteArray? = null
                    while (scriptFrame == null) {
                        val n = input.read(buf)
                        assertTrue(n > 0)
                        scriptFrame = decoder.push(buf.copyOfRange(0, n)).firstOrNull()
                    }
                    val scriptPlain = CmuxFastEdgeClient.decodeTransportPayload(
                        m2.rxCipher.decrypt(scriptFrame),
                        compressEnabled = true,
                    )
                    val compressedBytes = Base64.getDecoder().decode(scriptPlain.toString(Charsets.UTF_8).trim())
                    val inflatedScript = inflateRawForTest(compressedBytes).toString(Charsets.UTF_8)
                    assertEquals(pythonSource, inflatedScript)

                    // 4. Send S->C frames:
                    //    a) 0x00 raw frame with two NDJSON lines
                    val line1 = "{\"t\":\"connected\",\"gen\":1}\n{\"t\":\"part"
                    output.write(NoiseIK.encodeFrame(m2.txCipher.encrypt(byteArrayOf(0x00) + line1.toByteArray())))

                    //    b) 0x01 per-frame raw deflate completing the partial line + large inventory line
                    val bigPayload = "X".repeat(2048)
                    val line2 = "ial\",\"data\":\"$bigPayload\"}\n"
                    output.write(
                        NoiseIK.encodeFrame(
                            m2.txCipher.encrypt(byteArrayOf(0x01) + deflateRawForTest(line2.toByteArray())),
                        ),
                    )

                    //    c) 0x02 stateful Z_SYNC_FLUSH stream deflate across two frames sharing dictionary
                    val streamDeflater = Deflater(Deflater.BEST_SPEED, /* nowrap = */ true)
                    try {
                        val sharedPrefix = "{\"t\":\"grid\",\"rows\":[\"" + "ABCDEFGH_12345678_".repeat(40)
                        val sFrame1 = deflateSyncFlush(streamDeflater, (sharedPrefix + "1\"]}\n").toByteArray())
                        val sFrame2 = deflateSyncFlush(streamDeflater, (sharedPrefix + "2\"]}\n").toByteArray())
                        output.write(NoiseIK.encodeFrame(m2.txCipher.encrypt(byteArrayOf(0x02) + sFrame1)))
                        output.write(NoiseIK.encodeFrame(m2.txCipher.encrypt(byteArrayOf(0x02) + sFrame2)))
                    } finally {
                        streamDeflater.end()
                    }
                    output.flush()

                    // 5. Read 2 client commands (short <512B and large >=512B)
                    val receivedCmds = ArrayList<String>()
                    val cmdBuf = StringBuilder()
                    while (receivedCmds.size < 2) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        for (cf in decoder.push(buf.copyOfRange(0, n))) {
                            val pt = CmuxFastEdgeClient.decodeTransportPayload(
                                m2.rxCipher.decrypt(cf),
                                compressEnabled = true,
                            )
                            cmdBuf.append(pt.toString(Charsets.UTF_8))
                            while (true) {
                                val idx = cmdBuf.indexOf("\n")
                                if (idx < 0) break
                                receivedCmds.add(cmdBuf.substring(0, idx))
                                cmdBuf.delete(0, idx + 1)
                            }
                        }
                    }
                    assertEquals(2, receivedCmds.size)
                    assertEquals("""{"cmd":"ping"}""", receivedCmds[0])
                    assertTrue(receivedCmds[1].contains("Y".repeat(1200)))
                }
            } catch (t: Throwable) {
                serverErrors.add(t)
            }
        }

        try {
            val peer = FastEdgePeer(port = serverSocket.localPort, serverPublicKeyBase64 = serverPubB64)
            FastEdgeSession.connect(
                host = "127.0.0.1",
                peer = peer,
                clientId = "android-test",
                deviceKeyPair = clientStatic,
                hostLoopPythonSource = pythonSource,
                timeoutMs = 2_500,
                readTimeoutMs = 2_500,
            ).use { session ->
                assertFalse(session.scriptCached)
                assertTrue(session.compressEnabled)
                assertTrue(session.streamDeflateEnabled)
                assertEquals(32, session.handshakeHash.size)

                assertEquals("""{"t":"connected","gen":1}""", session.readLine())
                val partialLine = session.readLine()
                assertNotNull(partialLine)
                assertTrue(partialLine!!.startsWith("""{"t":"partial","data":"XXXX"""))
                assertEquals("""{"t":"partial","data":"${"X".repeat(2048)}"}""", partialLine)

                val streamLine1 = session.readLine()
                val streamLine2 = session.readLine()
                assertTrue(streamLine1!!.endsWith("1\"]}"))
                assertTrue(streamLine2!!.endsWith("2\"]}"))
                assertTrue(streamLine1.contains("ABCDEFGH_12345678_"))

                session.writeLine("""{"cmd":"ping"}""")
                session.writeLine("""{"cmd":"send","text":"${"Y".repeat(1200)}"}""")
            }
            serverFuture.get()
            if (serverErrors.isNotEmpty()) throw serverErrors.first()
        } finally {
            serverSocket.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun fastEdgeSessionHandlesCachedScriptAndCoalescedMsg2WithExtraFrame() {
        val clientStatic = NoiseIK.KeyPair.generate()
        val serverStatic = NoiseIK.KeyPair.generate()
        val serverPubB64 = Base64.getEncoder().encodeToString(serverStatic.publicKey)
        val fakeHash = "0123456789abcdef"

        val serverSocket = ServerSocket(0)
        val executor = Executors.newSingleThreadExecutor()
        val serverFuture = executor.submit {
            serverSocket.accept().use { sock ->
                val input = sock.getInputStream()
                val output = sock.getOutputStream()
                val decoder = NoiseIK.LengthFrameDecoder()
                val buf = ByteArray(8192)
                var msg1Frame: ByteArray? = null
                while (msg1Frame == null) {
                    val n = input.read(buf)
                    msg1Frame = decoder.push(buf.copyOfRange(0, n)).firstOrNull()
                }
                val responder = NoiseIK.Responder(localStatic = serverStatic)
                responder.readMessage1(msg1Frame)
                val ack = """{"v":1,"ok":true,"script_cached":true,"compress":true,"compress_stream":false}"""
                val m2 = responder.writeMessage2(ack.toByteArray(Charsets.UTF_8))

                // Coalesce msg2 and initial S->C connected frame in a single write
                val msg2Framed = NoiseIK.encodeFrame(m2.message)
                val connectedFramed = NoiseIK.encodeFrame(
                    m2.txCipher.encrypt(byteArrayOf(0x00) + "{\"t\":\"connected\",\"gen\":7}\n".toByteArray()),
                )
                output.write(msg2Framed + connectedFramed)
                output.flush()
            }
        }

        try {
            val peer = FastEdgePeer(port = serverSocket.localPort, serverPublicKeyBase64 = serverPubB64)
            FastEdgeSession.connect(
                host = "127.0.0.1",
                peer = peer,
                clientId = "cached-client",
                deviceKeyPair = clientStatic,
                scriptHash = fakeHash,
                timeoutMs = 2_500,
                readTimeoutMs = 2_500,
            ).use { session ->
                assertTrue(session.scriptCached)
                assertTrue(session.compressEnabled)
                assertFalse(session.streamDeflateEnabled)
                assertEquals("""{"t":"connected","gen":7}""", session.readLine())
                assertNull(session.readLine())
            }
            serverFuture.get()
        } finally {
            serverSocket.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun fastEdgeSessionInflatesLargeStreamFrameOver64KbAndRejectsRefusedHandshake() {
        val clientStatic = NoiseIK.KeyPair.generate()
        val serverStatic = NoiseIK.KeyPair.generate()
        val serverPubB64 = Base64.getEncoder().encodeToString(serverStatic.publicKey)

        // 1. > 64KB Z_SYNC_FLUSH stream frame
        val serverSocket = ServerSocket(0)
        val executor = Executors.newSingleThreadExecutor()
        val hugePayload = "0123456789abcdef".repeat(6_000) // 96 KB
        val hugeLine = """{"t":"grid","blob":"$hugePayload"}"""

        val serverFuture = executor.submit {
            serverSocket.accept().use { sock ->
                val input = sock.getInputStream()
                val output = sock.getOutputStream()
                val decoder = NoiseIK.LengthFrameDecoder()
                val buf = ByteArray(8192)
                var msg1Frame: ByteArray? = null
                while (msg1Frame == null) {
                    val n = input.read(buf)
                    msg1Frame = decoder.push(buf.copyOfRange(0, n)).firstOrNull()
                }
                val responder = NoiseIK.Responder(localStatic = serverStatic)
                responder.readMessage1(msg1Frame)
                val ack = """{"v":1,"ok":true,"script_cached":true,"compress":true,"compress_stream":true}"""
                val m2 = responder.writeMessage2(ack.toByteArray(Charsets.UTF_8))
                output.write(NoiseIK.encodeFrame(m2.message))

                val streamDeflater = Deflater(Deflater.BEST_SPEED, true)
                try {
                    val compressed = deflateSyncFlush(streamDeflater, (hugeLine + "\n").toByteArray())
                    output.write(NoiseIK.encodeFrame(m2.txCipher.encrypt(byteArrayOf(0x02) + compressed)))
                } finally {
                    streamDeflater.end()
                }
                output.flush()
            }
        }

        try {
            val peer = FastEdgePeer(port = serverSocket.localPort, serverPublicKeyBase64 = serverPubB64)
            FastEdgeSession.connect(
                host = "127.0.0.1",
                peer = peer,
                clientId = "large-stream",
                deviceKeyPair = clientStatic,
                scriptHash = "0123456789abcdef",
                timeoutMs = 2_500,
                readTimeoutMs = 2_500,
            ).use { session ->
                assertEquals(hugeLine, session.readLine())
            }
            serverFuture.get()
        } finally {
            serverSocket.close()
        }

        // 2. Handshake refusal (ok: false)
        val refuseSocket = ServerSocket(0)
        val refuseFuture = executor.submit {
            refuseSocket.accept().use { sock ->
                val input = sock.getInputStream()
                val output = sock.getOutputStream()
                val decoder = NoiseIK.LengthFrameDecoder()
                val buf = ByteArray(8192)
                var msg1Frame: ByteArray? = null
                while (msg1Frame == null) {
                    val n = input.read(buf)
                    msg1Frame = decoder.push(buf.copyOfRange(0, n)).firstOrNull()
                }
                val responder = NoiseIK.Responder(localStatic = serverStatic)
                responder.readMessage1(msg1Frame)
                val m2 = responder.writeMessage2("""{"v":1,"ok":false}""".toByteArray(Charsets.UTF_8))
                output.write(NoiseIK.encodeFrame(m2.message))
                output.flush()
            }
        }

        try {
            val peer = FastEdgePeer(port = refuseSocket.localPort, serverPublicKeyBase64 = serverPubB64)
            assertThrows(java.io.IOException::class.java) {
                FastEdgeSession.connect(
                    host = "127.0.0.1",
                    peer = peer,
                    clientId = "refused-client",
                    deviceKeyPair = clientStatic,
                    scriptHash = "0123456789abcdef",
                    timeoutMs = 2_500,
                )
            }
            refuseFuture.get()
        } finally {
            refuseSocket.close()
            executor.shutdownNow()
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun deflateRawForTest(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_SPEED, true)
        return try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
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

    private fun deflateSyncFlush(deflater: Deflater, data: ByteArray): ByteArray {
        deflater.setInput(data)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = deflater.deflate(buf, 0, buf.size, Deflater.SYNC_FLUSH)
            if (n > 0) out.write(buf, 0, n)
            if (n < buf.size) break
        }
        return out.toByteArray()
    }

    private fun inflateRawForTest(compressed: ByteArray): ByteArray {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                } else if (inflater.needsInput()) {
                    break
                }
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}

package dev.kevin.android.ssh

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class NoiseException(
    val code: String,
    message: String,
) : Exception(message)

/**
 * Noise Protocol Framework (Rev 34): `Noise_IK_25519_ChaChaPoly_SHA256`.
 *
 * Pure Kotlin / JDK 17 + Android API 26+ implementation (RFC 7748 X25519,
 * RFC 8439 ChaCha20-Poly1305, SHA-256, HMAC-SHA256), wire-compatible with
 * `plugin/helper/kevind/noise-ik.js` and `Sources/Heeler/Transport/FastEdge/NoiseIK.swift`.
 */
object NoiseIK {
    val PROTOCOL_NAME: ByteArray = "Noise_IK_25519_ChaChaPoly_SHA256".toByteArray(Charsets.US_ASCII)
    val DEFAULT_PROLOGUE: ByteArray = "kevin-fast-edge-v1".toByteArray(Charsets.US_ASCII)
    const val MAX_FRAME_BYTES: Int = 16 * 1024 * 1024

    private val secureRandom = SecureRandom()
    private val X25519_BASEPOINT = ByteArray(32).apply { this[0] = 9 }

    class KeyPair(
        rawPrivateKey: ByteArray,
        rawPublicKey: ByteArray,
    ) {
        val privateKey: ByteArray = rawPrivateKey.copyOf()
        val publicKey: ByteArray = rawPublicKey.copyOf()

        init {
            if (privateKey.size != 32 || publicKey.size != 32) {
                throw NoiseException("invalid_key", "X25519 keys must be 32 bytes")
            }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is KeyPair) return false
            return constantTimeEquals(privateKey, other.privateKey) &&
                constantTimeEquals(publicKey, other.publicKey)
        }

        override fun hashCode(): Int {
            var result = privateKey.contentHashCode()
            result = 31 * result + publicKey.contentHashCode()
            return result
        }

        companion object {
            fun generate(): KeyPair {
                val priv = ByteArray(32)
                secureRandom.nextBytes(priv)
                // Clamp private scalar per RFC 7748 Section 5 for canonical storage,
                // matching CryptoKit / OpenSSL raw key generation.
                priv[0] = (priv[0].toInt() and 248).toByte()
                priv[31] = ((priv[31].toInt() and 127) or 64).toByte()
                val pub = publicKeyFromPrivate(priv)
                return KeyPair(priv, pub)
            }

            fun fromPrivateKey(rawPrivateKey: ByteArray): KeyPair {
                val pub = publicKeyFromPrivate(rawPrivateKey)
                return KeyPair(rawPrivateKey, pub)
            }
        }
    }

    fun generateKeyPair(): KeyPair = KeyPair.generate()

    fun publicKeyFromPrivate(rawPrivateKey: ByteArray): ByteArray {
        if (rawPrivateKey.size != 32) {
            throw NoiseException("invalid_key", "X25519 private key must be 32 bytes")
        }
        return x25519ScalarMult(rawPrivateKey, X25519_BASEPOINT)
    }

    fun dh(rawPrivateKey: ByteArray, rawPublicKey: ByteArray): ByteArray {
        if (rawPrivateKey.size != 32 || rawPublicKey.size != 32) {
            throw NoiseException("invalid_key", "X25519 keys must be 32 bytes")
        }
        val shared = x25519ScalarMult(rawPrivateKey, rawPublicKey)
        var nonZero = 0
        for (b in shared) {
            nonZero = nonZero or (b.toInt() and 0xFF)
        }
        if (nonZero == 0) {
            throw NoiseException("invalid_dh", "X25519 shared secret is all zero")
        }
        return shared
    }

    class CipherState(key: ByteArray? = null) {
        private var keyBytes: ByteArray? = key?.also {
            if (it.size != 32) throw NoiseException("invalid_key", "Cipher key must be 32 bytes")
        }?.copyOf()
        private var nonceCounter: Long = 0L

        val hasKey: Boolean
            get() = keyBytes != null

        fun initializeKey(key: ByteArray) {
            if (key.size != 32) throw NoiseException("invalid_key", "Cipher key must be 32 bytes")
            keyBytes = key.copyOf()
            nonceCounter = 0L
        }

        fun encryptWithAd(ad: ByteArray, plaintext: ByteArray): ByteArray {
            val k = keyBytes ?: return plaintext.copyOf()
            val nonce = nextNonceAndAdvance()
            return chacha20Poly1305Encrypt(k, nonce, plaintext, ad)
        }

        fun decryptWithAd(ad: ByteArray, ciphertext: ByteArray): ByteArray {
            val k = keyBytes ?: return ciphertext.copyOf()
            if (ciphertext.size < 16) {
                throw NoiseException("decrypt_failed", "ciphertext shorter than auth tag")
            }
            val nonce = peekNonce()
            val plain = try {
                chacha20Poly1305Decrypt(k, nonce, ciphertext, ad)
            } catch (e: NoiseException) {
                throw e
            }
            nonceCounter += 1L
            return plain
        }

        fun encrypt(plaintext: ByteArray): ByteArray = encryptWithAd(ByteArray(0), plaintext)

        fun decrypt(ciphertext: ByteArray): ByteArray = decryptWithAd(ByteArray(0), ciphertext)

        private fun peekNonce(): ByteArray {
            // Unsigned 64-bit max (0xFFFFFFFFFFFFFFFF) is forbidden by Noise spec.
            if (nonceCounter == -1L) {
                throw NoiseException("nonce_overflow", "Noise cipher nonce exhausted")
            }
            val buf = ByteArray(12)
            var v = nonceCounter
            for (i in 0 until 8) {
                buf[4 + i] = (v and 0xFFL).toByte()
                v = v ushr 8
            }
            return buf
        }

        private fun nextNonceAndAdvance(): ByteArray {
            val buf = peekNonce()
            nonceCounter += 1L
            return buf
        }
    }

    class SymmetricState(protocolName: ByteArray = PROTOCOL_NAME) {
        private val cipher = CipherState()
        private var h: ByteArray
        private var ck: ByteArray

        init {
            h = if (protocolName.size <= 32) {
                protocolName.copyOf(32)
            } else {
                sha256(protocolName)
            }
            ck = h.copyOf()
        }

        val handshakeHash: ByteArray
            get() = h.copyOf()

        fun mixHash(data: ByteArray) {
            h = sha256(h, data)
        }

        fun mixKey(ikm: ByteArray) {
            val (nextCk, tempK) = hkdf2(ck, ikm)
            ck = nextCk
            cipher.initializeKey(tempK)
        }

        fun encryptAndHash(plaintext: ByteArray): ByteArray {
            val ct = cipher.encryptWithAd(h, plaintext)
            mixHash(ct)
            return ct
        }

        fun decryptAndHash(ciphertext: ByteArray): ByteArray {
            val pt = cipher.decryptWithAd(h, ciphertext)
            mixHash(ciphertext)
            return pt
        }

        fun split(): Pair<CipherState, CipherState> {
            val (k1, k2) = hkdf2(ck, ByteArray(0))
            return CipherState(k1) to CipherState(k2)
        }
    }

    data class HandshakeResult(
        val payload: ByteArray,
        val txCipher: CipherState,
        val rxCipher: CipherState,
        val handshakeHash: ByteArray,
    )

    class Initiator(
        private val localStatic: KeyPair,
        remoteStaticPub: ByteArray,
        prologue: ByteArray = DEFAULT_PROLOGUE,
        private var ephemeral: KeyPair? = null,
    ) {
        private val remoteStatic: ByteArray
        private val state: SymmetricState
        private var step: Int = 0

        init {
            if (remoteStaticPub.size != 32) {
                throw NoiseException("invalid_key", "X25519 remote static key must be 32 bytes")
            }
            remoteStatic = remoteStaticPub.copyOf()
            state = SymmetricState()
            state.mixHash(prologue)
            state.mixHash(remoteStatic)
        }

        fun writeMessage1(payload: ByteArray = ByteArray(0)): ByteArray {
            if (step != 0) throw NoiseException("invalid_state", "message 1 already written")
            val e = ephemeral ?: KeyPair.generate().also { ephemeral = it }
            state.mixHash(e.publicKey)
            state.mixKey(dh(e.privateKey, remoteStatic))
            val encS = state.encryptAndHash(localStatic.publicKey)
            state.mixKey(dh(localStatic.privateKey, remoteStatic))
            val encPayload = state.encryptAndHash(payload)
            step = 1
            val out = ByteArray(32 + encS.size + encPayload.size)
            e.publicKey.copyInto(out, destinationOffset = 0)
            encS.copyInto(out, destinationOffset = 32)
            encPayload.copyInto(out, destinationOffset = 32 + encS.size)
            return out
        }

        fun readMessage2(message: ByteArray): HandshakeResult {
            if (step != 1) throw NoiseException("invalid_state", "expected message 2 after message 1")
            val e = ephemeral ?: throw NoiseException("invalid_state", "missing ephemeral key")
            if (message.size < 32 + 16) {
                throw NoiseException("invalid_frame", "message 2 too short")
            }
            val rePub = message.copyOfRange(0, 32)
            val encPayload = message.copyOfRange(32, message.size)
            state.mixHash(rePub)
            state.mixKey(dh(e.privateKey, rePub))
            state.mixKey(dh(localStatic.privateKey, rePub))
            val payload = state.decryptAndHash(encPayload)
            val (txCipher, rxCipher) = state.split()
            step = 2
            return HandshakeResult(
                payload = payload,
                txCipher = txCipher,
                rxCipher = rxCipher,
                handshakeHash = state.handshakeHash,
            )
        }
    }

    data class Message1Result(
        val ephemeralPub: ByteArray,
        val remoteStaticPub: ByteArray,
        val payload: ByteArray,
    )

    data class Message2Result(
        val message: ByteArray,
        val txCipher: CipherState,
        val rxCipher: CipherState,
        val handshakeHash: ByteArray,
    )

    class Responder(
        private val localStatic: KeyPair,
        prologue: ByteArray = DEFAULT_PROLOGUE,
        private var ephemeral: KeyPair? = null,
    ) {
        private val state: SymmetricState = SymmetricState()
        private var rePub: ByteArray? = null
        private var rsPub: ByteArray? = null
        private var step: Int = 0

        init {
            state.mixHash(prologue)
            state.mixHash(localStatic.publicKey)
        }

        fun readMessage1(
            message: ByteArray,
            isAuthorized: ((ByteArray) -> Boolean)? = null,
        ): Message1Result {
            if (step != 0) throw NoiseException("invalid_state", "message 1 already read")
            // 32 (e) + 48 (enc_s) + 16 (min enc_payload tag) = 96 bytes minimum.
            if (message.size < 96) throw NoiseException("invalid_frame", "message 1 too short")
            val re = message.copyOfRange(0, 32)
            val encS = message.copyOfRange(32, 80)
            val encPayload = message.copyOfRange(80, message.size)
            state.mixHash(re)
            state.mixKey(dh(localStatic.privateKey, re))
            val rs = state.decryptAndHash(encS)
            if (isAuthorized != null && !isAuthorized(rs)) {
                throw NoiseException("unauthorized", "unknown client static key")
            }
            state.mixKey(dh(localStatic.privateKey, rs))
            val payload = state.decryptAndHash(encPayload)
            rePub = re
            rsPub = rs
            step = 1
            return Message1Result(ephemeralPub = re, remoteStaticPub = rs, payload = payload)
        }

        fun writeMessage2(payload: ByteArray = ByteArray(0)): Message2Result {
            if (step != 1) throw NoiseException("invalid_state", "expected message 1 before message 2")
            val re = rePub ?: throw NoiseException("invalid_state", "missing remote ephemeral key")
            val rs = rsPub ?: throw NoiseException("invalid_state", "missing remote static key")
            val e = ephemeral ?: KeyPair.generate().also { ephemeral = it }
            state.mixHash(e.publicKey)
            state.mixKey(dh(e.privateKey, re))
            state.mixKey(dh(e.privateKey, rs))
            val encPayload = state.encryptAndHash(payload)
            val (rxCipher, txCipher) = state.split()
            step = 2
            val out = ByteArray(32 + encPayload.size)
            e.publicKey.copyInto(out, destinationOffset = 0)
            encPayload.copyInto(out, destinationOffset = 32)
            return Message2Result(
                message = out,
                txCipher = txCipher,
                rxCipher = rxCipher,
                handshakeHash = state.handshakeHash,
            )
        }
    }

    fun encodeFrame(body: ByteArray): ByteArray {
        if (body.size > MAX_FRAME_BYTES) {
            throw NoiseException("frame_too_large", "frame ${body.size} exceeds limit $MAX_FRAME_BYTES")
        }
        val out = ByteArray(4 + body.size)
        val len = body.size
        out[0] = ((len ushr 24) and 0xFF).toByte()
        out[1] = ((len ushr 16) and 0xFF).toByte()
        out[2] = ((len ushr 8) and 0xFF).toByte()
        out[3] = (len and 0xFF).toByte()
        body.copyInto(out, destinationOffset = 4)
        return out
    }

    class LengthFrameDecoder(
        private val maxBytes: Int = MAX_FRAME_BYTES,
    ) {
        private var buffer = ByteArray(0)

        fun push(chunk: ByteArray): List<ByteArray> {
            if (chunk.isNotEmpty()) {
                buffer = if (buffer.isEmpty()) chunk.copyOf() else buffer + chunk
            }
            val frames = ArrayList<ByteArray>()
            var offset = 0
            while (buffer.size - offset >= 4) {
                val len = ((buffer[offset].toInt() and 0xFF) shl 24) or
                    ((buffer[offset + 1].toInt() and 0xFF) shl 16) or
                    ((buffer[offset + 2].toInt() and 0xFF) shl 8) or
                    (buffer[offset + 3].toInt() and 0xFF)
                if (len < 0 || len > maxBytes) {
                    throw NoiseException("frame_too_large", "frame $len exceeds limit $maxBytes")
                }
                if (buffer.size - offset < 4 + len) break
                frames.add(buffer.copyOfRange(offset + 4, offset + 4 + len))
                offset += 4 + len
            }
            if (offset > 0) {
                buffer = if (offset >= buffer.size) ByteArray(0) else buffer.copyOfRange(offset, buffer.size)
            }
            return frames
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].toInt() xor b[i].toInt())
        }
        return diff == 0
    }

    // MARK: - SHA-256 & HKDF-SHA256

    private fun sha256(a: ByteArray, b: ByteArray? = null): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(a)
        if (b != null) md.update(b)
        return md.digest()
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        // Mac.init requires a non-empty key; Noise ck is always 32 bytes.
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun hkdf2(chainingKey: ByteArray, inputKeyMaterial: ByteArray): Pair<ByteArray, ByteArray> {
        val tempKey = hmacSha256(chainingKey, inputKeyMaterial)
        val output1 = hmacSha256(tempKey, byteArrayOf(0x01))
        val in2 = ByteArray(output1.size + 1)
        output1.copyInto(in2)
        in2[output1.size] = 0x02
        val output2 = hmacSha256(tempKey, in2)
        return output1 to output2
    }

    // MARK: - RFC 7748 X25519 (16-limb GF(2^255 - 19))

    private fun x25519ScalarMult(scalar: ByteArray, uCoord: ByteArray): ByteArray {
        val z = scalar.copyOf()
        z[0] = (z[0].toInt() and 248).toByte()
        z[31] = ((z[31].toInt() and 127) or 64).toByte()

        val x = unpack25519(uCoord)
        val a = LongArray(16)
        val b = x.copyOf()
        val c = LongArray(16)
        val d = LongArray(16)
        val e = LongArray(16)
        val f = LongArray(16)
        a[0] = 1L
        d[0] = 1L

        val c121665 = LongArray(16).apply {
            this[0] = 0xDB41L
            this[1] = 1L
        }

        for (i in 254 downTo 0) {
            val r = ((z[i ushr 3].toInt() ushr (i and 7)) and 1).toLong()
            sel25519(a, b, r)
            sel25519(c, d, r)
            gfAdd(e, a, c)
            gfSub(a, a, c)
            gfAdd(c, b, d)
            gfSub(b, b, d)
            gfSquare(d, e)
            gfSquare(f, a)
            gfMul(a, c, a)
            gfMul(c, b, e)
            gfAdd(e, a, c)
            gfSub(a, a, c)
            gfSquare(b, a)
            gfSub(c, d, f)
            gfMul(a, c, c121665)
            gfAdd(a, a, d)
            gfMul(c, c, a)
            gfMul(a, d, f)
            gfMul(d, b, x)
            gfSquare(b, e)
            sel25519(a, b, r)
            sel25519(c, d, r)
        }

        val inv = inv25519(c)
        val out = LongArray(16)
        gfMul(out, a, inv)
        return pack25519(out)
    }

    private fun unpack25519(n: ByteArray): LongArray {
        val o = LongArray(16)
        for (i in 0 until 16) {
            o[i] = (n[2 * i].toLong() and 0xFFL) + ((n[2 * i + 1].toLong() and 0xFFL) shl 8)
        }
        o[15] = o[15] and 0x7FFFL
        return o
    }

    private fun pack25519(o: LongArray): ByteArray {
        val t = o.copyOf()
        car25519(t)
        car25519(t)
        car25519(t)
        val m = LongArray(16)
        for (j in 0 until 2) {
            m[0] = t[0] - 0xFFEDL
            for (i in 1 until 15) {
                m[i] = t[i] - 0xFFFFL - ((m[i - 1] shr 16) and 1L)
                m[i - 1] = m[i - 1] and 0xFFFFL
            }
            m[15] = t[15] - 0x7FFFL - ((m[14] shr 16) and 1L)
            val b = (m[15] shr 16) and 1L
            m[15] = m[15] and 0xFFFFL
            sel25519(t, m, 1L - b)
        }
        val out = ByteArray(32)
        for (i in 0 until 16) {
            out[2 * i] = (t[i] and 0xFFL).toByte()
            out[2 * i + 1] = ((t[i] shr 8) and 0xFFL).toByte()
        }
        return out
    }

    private fun car25519(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) {
                o[i + 1] += c - 1L
            } else {
                o[0] += 38L * (c - 1L)
            }
            o[i] -= c shl 16
        }
    }

    private fun sel25519(p: LongArray, q: LongArray, b: Long) {
        val c = -(b and 1L)
        for (i in 0 until 16) {
            val t = c and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    private fun gfAdd(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] + b[i]
    }

    private fun gfSub(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] - b[i]
    }

    private fun gfMul(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) {
            for (j in 0 until 16) {
                t[i + j] += a[i] * b[j]
            }
        }
        for (i in 0 until 15) {
            t[i] += 38L * t[i + 16]
        }
        for (i in 0 until 16) o[i] = t[i]
        car25519(o)
        car25519(o)
    }

    private fun gfSquare(o: LongArray, a: LongArray) {
        gfMul(o, a, a)
    }

    private fun inv25519(i: LongArray): LongArray {
        val c = i.copyOf()
        for (a in 253 downTo 0) {
            gfSquare(c, c)
            if (a != 2 && a != 4) gfMul(c, c, i)
        }
        return c
    }

    // MARK: - RFC 8439 ChaCha20-Poly1305

    internal fun chacha20Poly1305Encrypt(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        if (key.size != 32) throw NoiseException("invalid_key", "ChaCha20 key must be 32 bytes")
        if (nonce.size != 12) throw NoiseException("invalid_frame", "ChaCha20 nonce must be 12 bytes")
        val otk = chacha20Block(key, 0, nonce)
        val ciphertext = chacha20Xor(key, 1, nonce, plaintext)
        val tag = poly1305Tag(otk, aad, ciphertext)
        val out = ByteArray(ciphertext.size + 16)
        ciphertext.copyInto(out, destinationOffset = 0)
        tag.copyInto(out, destinationOffset = ciphertext.size)
        return out
    }

    internal fun chacha20Poly1305Decrypt(
        key: ByteArray,
        nonce: ByteArray,
        ciphertextWithTag: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        if (key.size != 32) throw NoiseException("invalid_key", "ChaCha20 key must be 32 bytes")
        if (nonce.size != 12) throw NoiseException("invalid_frame", "ChaCha20 nonce must be 12 bytes")
        if (ciphertextWithTag.size < 16) {
            throw NoiseException("decrypt_failed", "ciphertext shorter than auth tag")
        }
        val ctLen = ciphertextWithTag.size - 16
        val ciphertext = ciphertextWithTag.copyOfRange(0, ctLen)
        val providedTag = ciphertextWithTag.copyOfRange(ctLen, ciphertextWithTag.size)
        val otk = chacha20Block(key, 0, nonce)
        val expectedTag = poly1305Tag(otk, aad, ciphertext)
        if (!constantTimeEquals(expectedTag, providedTag)) {
            throw NoiseException("decrypt_failed", "AEAD authentication failed")
        }
        return chacha20Xor(key, 1, nonce, ciphertext)
    }

    private fun le32Int(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun le32Long(b: ByteArray, off: Int): Long =
        le32Int(b, off).toLong() and 0xFFFFFFFFL

    private fun writeLe32(out: ByteArray, off: Int, v: Int) {
        out[off] = (v and 0xFF).toByte()
        out[off + 1] = ((v ushr 8) and 0xFF).toByte()
        out[off + 2] = ((v ushr 16) and 0xFF).toByte()
        out[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun chacha20Block(key: ByteArray, counter: Int, nonce: ByteArray): ByteArray {
        val state = IntArray(16)
        state[0] = 0x61707865
        state[1] = 0x3320646E
        state[2] = 0x79622D32
        state[3] = 0x6B206574
        for (i in 0 until 8) state[4 + i] = le32Int(key, i * 4)
        state[12] = counter
        state[13] = le32Int(nonce, 0)
        state[14] = le32Int(nonce, 4)
        state[15] = le32Int(nonce, 8)

        val x = state.copyOf()
        for (round in 0 until 10) {
            quarterRound(x, 0, 4, 8, 12)
            quarterRound(x, 1, 5, 9, 13)
            quarterRound(x, 2, 6, 10, 14)
            quarterRound(x, 3, 7, 11, 15)
            quarterRound(x, 0, 5, 10, 15)
            quarterRound(x, 1, 6, 11, 12)
            quarterRound(x, 2, 7, 8, 13)
            quarterRound(x, 3, 4, 9, 14)
        }
        val out = ByteArray(64)
        for (i in 0 until 16) {
            writeLe32(out, i * 4, x[i] + state[i])
        }
        return out
    }

    private fun quarterRound(x: IntArray, a: Int, b: Int, c: Int, d: Int) {
        x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(16)
        x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(12)
        x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(8)
        x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(7)
    }

    private fun chacha20Xor(key: ByteArray, initialCounter: Int, nonce: ByteArray, input: ByteArray): ByteArray {
        val out = ByteArray(input.size)
        var counter = initialCounter
        var offset = 0
        while (offset < input.size) {
            val block = chacha20Block(key, counter++, nonce)
            val take = minOf(64, input.size - offset)
            for (i in 0 until take) {
                out[offset + i] = (input[offset + i].toInt() xor block[i].toInt()).toByte()
            }
            offset += take
        }
        return out
    }

    private fun poly1305Tag(otk: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        val macInput = ByteArrayOutputStream(aad.size + ciphertext.size + 48)
        macInput.write(aad)
        val aadPad = (16 - (aad.size % 16)) % 16
        for (i in 0 until aadPad) macInput.write(0)
        macInput.write(ciphertext)
        val ctPad = (16 - (ciphertext.size % 16)) % 16
        for (i in 0 until ctPad) macInput.write(0)
        writeUInt64LE(macInput, aad.size.toLong())
        writeUInt64LE(macInput, ciphertext.size.toLong())
        return poly1305Mac(macInput.toByteArray(), otk)
    }

    private fun writeUInt64LE(out: ByteArrayOutputStream, v: Long) {
        var x = v
        for (i in 0 until 8) {
            out.write((x and 0xFFL).toInt())
            x = x ushr 8
        }
    }

    private fun poly1305Mac(msg: ByteArray, otk: ByteArray): ByteArray {
        // Clamp r (otk[0..15]) per RFC 8439 Section 2.5
        val rBytes = otk.copyOfRange(0, 16)
        rBytes[3] = (rBytes[3].toInt() and 15).toByte()
        rBytes[7] = (rBytes[7].toInt() and 15).toByte()
        rBytes[11] = (rBytes[11].toInt() and 15).toByte()
        rBytes[15] = (rBytes[15].toInt() and 15).toByte()
        rBytes[4] = (rBytes[4].toInt() and 252).toByte()
        rBytes[8] = (rBytes[8].toInt() and 252).toByte()
        rBytes[12] = (rBytes[12].toInt() and 252).toByte()

        val t0 = le32Long(rBytes, 0)
        val t1 = le32Long(rBytes, 4)
        val t2 = le32Long(rBytes, 8)
        val t3 = le32Long(rBytes, 12)

        val r0 = t0 and 0x3FFFFFFL
        val r1 = ((t0 ushr 26) or (t1 shl 6)) and 0x3FFFFFFL
        val r2 = ((t1 ushr 20) or (t2 shl 12)) and 0x3FFFFFFL
        val r3 = ((t2 ushr 14) or (t3 shl 18)) and 0x3FFFFFFL
        val r4 = (t3 ushr 8) and 0x3FFFFFFL

        val s1 = r1 * 5L
        val s2 = r2 * 5L
        val s3 = r3 * 5L
        val s4 = r4 * 5L

        var h0 = 0L
        var h1 = 0L
        var h2 = 0L
        var h3 = 0L
        var h4 = 0L

        val block = ByteArray(16)
        var offset = 0
        while (offset < msg.size) {
            val remaining = msg.size - offset
            val len = minOf(16, remaining)
            val hibit: Long
            if (len == 16) {
                msg.copyInto(block, destinationOffset = 0, startIndex = offset, endIndex = offset + 16)
                hibit = 1L shl 24
            } else {
                block.fill(0)
                msg.copyInto(block, destinationOffset = 0, startIndex = offset, endIndex = offset + len)
                block[len] = 1
                hibit = 0L
            }

            val b0 = le32Long(block, 0)
            val b1 = le32Long(block, 4)
            val b2 = le32Long(block, 8)
            val b3 = le32Long(block, 12)

            h0 += b0 and 0x3FFFFFFL
            h1 += ((b0 ushr 26) or (b1 shl 6)) and 0x3FFFFFFL
            h2 += ((b1 ushr 20) or (b2 shl 12)) and 0x3FFFFFFL
            h3 += ((b2 ushr 14) or (b3 shl 18)) and 0x3FFFFFFL
            h4 += (b3 ushr 8) or hibit

            var d0 = h0 * r0 + h1 * s4 + h2 * s3 + h3 * s2 + h4 * s1
            var d1 = h0 * r1 + h1 * r0 + h2 * s4 + h3 * s3 + h4 * s2
            var d2 = h0 * r2 + h1 * r1 + h2 * r0 + h3 * s4 + h4 * s3
            var d3 = h0 * r3 + h1 * r2 + h2 * r1 + h3 * r0 + h4 * s4
            var d4 = h0 * r4 + h1 * r3 + h2 * r2 + h3 * r1 + h4 * r0

            var c = d0 ushr 26; h0 = d0 and 0x3FFFFFFL; d1 += c
            c = d1 ushr 26; h1 = d1 and 0x3FFFFFFL; d2 += c
            c = d2 ushr 26; h2 = d2 and 0x3FFFFFFL; d3 += c
            c = d3 ushr 26; h3 = d3 and 0x3FFFFFFL; d4 += c
            c = d4 ushr 26; h4 = d4 and 0x3FFFFFFL; h0 += c * 5L
            c = h0 ushr 26; h0 = h0 and 0x3FFFFFFL; h1 += c

            offset += len
        }

        // Full carry & conditional subtraction of p = 2^130 - 5
        var c = h1 ushr 26; h1 = h1 and 0x3FFFFFFL; h2 += c
        c = h2 ushr 26; h2 = h2 and 0x3FFFFFFL; h3 += c
        c = h3 ushr 26; h3 = h3 and 0x3FFFFFFL; h4 += c
        c = h4 ushr 26; h4 = h4 and 0x3FFFFFFL; h0 += c * 5L
        c = h0 ushr 26; h0 = h0 and 0x3FFFFFFL; h1 += c

        var g0 = h0 + 5L
        c = g0 ushr 26; g0 = g0 and 0x3FFFFFFL
        var g1 = h1 + c; c = g1 ushr 26; g1 = g1 and 0x3FFFFFFL
        var g2 = h2 + c; c = g2 ushr 26; g2 = g2 and 0x3FFFFFFL
        var g3 = h3 + c; c = g3 ushr 26; g3 = g3 and 0x3FFFFFFL
        val g4 = h4 + c - (1L shl 26)

        var mask = (g4 ushr 63) - 1L
        g0 = g0 and mask
        g1 = g1 and mask
        g2 = g2 and mask
        g3 = g3 and mask
        val g4Masked = g4 and mask
        mask = mask.inv()
        h0 = (h0 and mask) or g0
        h1 = (h1 and mask) or g1
        h2 = (h2 and mask) or g2
        h3 = (h3 and mask) or g3
        h4 = (h4 and mask) or g4Masked

        val f0 = (h0 or (h1 shl 26)) and 0xFFFFFFFFL
        val f1 = ((h1 ushr 6) or (h2 shl 20)) and 0xFFFFFFFFL
        val f2 = ((h2 ushr 12) or (h3 shl 14)) and 0xFFFFFFFFL
        val f3 = ((h3 ushr 18) or (h4 shl 8)) and 0xFFFFFFFFL

        var sum = f0 + le32Long(otk, 16)
        val o0 = sum.toInt(); sum = sum ushr 32
        sum += f1 + le32Long(otk, 20)
        val o1 = sum.toInt(); sum = sum ushr 32
        sum += f2 + le32Long(otk, 24)
        val o2 = sum.toInt(); sum = sum ushr 32
        sum += f3 + le32Long(otk, 28)
        val o3 = sum.toInt()

        val tag = ByteArray(16)
        writeLe32(tag, 0, o0)
        writeLe32(tag, 4, o1)
        writeLe32(tag, 8, o2)
        writeLe32(tag, 12, o3)
        return tag
    }
}

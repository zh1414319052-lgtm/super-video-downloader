package com.myAllVideoBrowser.updates

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Self-contained pure-Kotlin RFC 8032 Ed25519 signature verifier and strict RFC 4648 Base64 codec.
 *
 * Works identically on Android API 24+ and pure JVM unit tests without extra dependencies or
 * platform crypto provider discrepancies. Enforces non-malleability (`S < L`, canonical `y < p`).
 */
internal object Ed25519Verifier {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val TWO: BigInteger = BigInteger.valueOf(2)
    private val THREE: BigInteger = BigInteger.valueOf(3)
    private val EIGHT: BigInteger = BigInteger.valueOf(8)

    // d = -121665 * inv(121666) mod p
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P))
        .mod(P)

    // sqrt(-1) = 2^((p - 1) / 4) mod p
    private val SQRT_M1: BigInteger = TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

    // (p + 3) / 8
    private val P_PLUS_3_DIV_8: BigInteger = P.add(THREE).shiftRight(3)

    // Base point B = (Bx, By) where By = 4 * inv(5) mod p and Bx is even
    private val BY: BigInteger = BigInteger.valueOf(4)
        .multiply(BigInteger.valueOf(5).modInverse(P))
        .mod(P)
    private val BX: BigInteger = recoverX(BY, signBit = 0)
        ?: throw IllegalStateException("Invalid Ed25519 base point")
    private val BASE_POINT: ExtPoint = ExtPoint(BX, BY, BigInteger.ONE, BX.multiply(BY).mod(P))
    private val IDENTITY: ExtPoint = ExtPoint(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

    private data class ExtPoint(
        val x: BigInteger,
        val y: BigInteger,
        val z: BigInteger,
        val t: BigInteger
    )

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false

        val aPoint = decodePoint(publicKey) ?: return false
        val rBytes = signature.copyOfRange(0, 32)
        val sBytes = signature.copyOfRange(32, 64)

        val rPoint = decodePoint(rBytes) ?: return false
        val sScalar = decodeLittleEndianUnsigned(sBytes)
        if (sScalar >= L) return false

        val hDigest = MessageDigest.getInstance("SHA-512").run {
            update(rBytes)
            update(publicKey)
            update(message)
            digest()
        }
        val kScalar = decodeLittleEndianUnsigned(hDigest).mod(L)

        // RFC 8032 section 5.1.7: verify [8][S]B == [8]R + [8][k]A
        val lhs = scalarMul(scalarMul(BASE_POINT, sScalar), EIGHT)
        val rhs = scalarMul(pointAdd(rPoint, scalarMul(aPoint, kScalar)), EIGHT)
        return pointEquals(lhs, rhs)
    }

    private fun decodePoint(encoded: ByteArray): ExtPoint? {
        if (encoded.size != 32) return null
        val copy = encoded.copyOf()
        val signBit = (copy[31].toInt() ushr 7) and 1
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        val y = decodeLittleEndianUnsigned(copy)
        if (y >= P) return null
        val x = recoverX(y, signBit) ?: return null
        return ExtPoint(x, y, BigInteger.ONE, x.multiply(y).mod(P))
    }

    private fun recoverX(y: BigInteger, signBit: Int): BigInteger? {
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val vInv = try {
            v.modInverse(P)
        } catch (_: ArithmeticException) {
            return null
        }
        val x2 = u.multiply(vInv).mod(P)
        if (x2 == BigInteger.ZERO) {
            return if (signBit == 1) null else BigInteger.ZERO
        }
        var x = x2.modPow(P_PLUS_3_DIV_8, P)
        if (x.multiply(x).subtract(x2).mod(P) != BigInteger.ZERO) {
            x = x.multiply(SQRT_M1).mod(P)
        }
        if (x.multiply(x).subtract(x2).mod(P) != BigInteger.ZERO) {
            return null
        }
        if (x.testBit(0) != (signBit == 1)) {
            x = P.subtract(x)
        }
        return x
    }

    // Unified twisted Edwards extended-coordinate addition (a = -1)
    private fun pointAdd(p1: ExtPoint, p2: ExtPoint): ExtPoint {
        val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
        val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
        val c = TWO.multiply(p1.t).multiply(p2.t).multiply(D).mod(P)
        val d = TWO.multiply(p1.z).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return ExtPoint(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P)
        )
    }

    private fun scalarMul(point: ExtPoint, scalar: BigInteger): ExtPoint {
        var result = IDENTITY
        var addend = point
        var k = scalar
        while (k.signum() > 0) {
            if (k.testBit(0)) {
                result = pointAdd(result, addend)
            }
            addend = pointAdd(addend, addend)
            k = k.shiftRight(1)
        }
        return result
    }

    private fun pointEquals(p1: ExtPoint, p2: ExtPoint): Boolean {
        val xEq = p1.x.multiply(p2.z).subtract(p2.x.multiply(p1.z)).mod(P) == BigInteger.ZERO
        val yEq = p1.y.multiply(p2.z).subtract(p2.y.multiply(p1.z)).mod(P) == BigInteger.ZERO
        return xEq && yEq
    }

    private fun decodeLittleEndianUnsigned(bytes: ByteArray): BigInteger {
        val bigEndian = ByteArray(bytes.size)
        for (i in bytes.indices) {
            bigEndian[i] = bytes[bytes.size - 1 - i]
        }
        return BigInteger(1, bigEndian)
    }
}

/**
 * Pure-Kotlin strict RFC 4648 Standard Base64 codec (no android.util.Base64 stub pitfalls).
 */
internal object StrictBase64 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in ALPHABET.indices) {
            this[ALPHABET[i].code] = i
        }
    }

    fun encode(input: ByteArray): String {
        if (input.isEmpty()) return ""
        val out = StringBuilder(((input.size + 2) / 3) * 4)
        var i = 0
        while (i < input.size) {
            val b0 = input[i].toInt() and 0xFF
            val has1 = i + 1 < input.size
            val has2 = i + 2 < input.size
            val b1 = if (has1) input[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) input[i + 2].toInt() and 0xFF else 0
            out.append(ALPHABET[b0 ushr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            out.append(if (has1) ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
            out.append(if (has2) ALPHABET[b2 and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun decodeCanonical(text: String, maxBytes: Int): ByteArray? {
        if (text.isEmpty() || text.length % 4 != 0) return null
        val maxChars = ((maxBytes + 2) / 3) * 4
        if (text.length > maxChars) return null

        var pad = 0
        if (text.endsWith("==")) pad = 2
        else if (text.endsWith("=")) pad = 1

        val outLen = (text.length / 4) * 3 - pad
        if (outLen < 0 || outLen > maxBytes) return null
        val out = ByteArray(outLen)

        var outIdx = 0
        var i = 0
        while (i < text.length) {
            val isLast = (i + 4 == text.length)
            val c0 = decodeChar(text[i])
            val c1 = decodeChar(text[i + 1])
            if (c0 < 0 || c1 < 0) return null

            val ch2 = text[i + 2]
            val ch3 = text[i + 3]

            if (isLast && pad == 2) {
                if (ch2 != '=' || ch3 != '=') return null
                // Non-canonical trailing bits check
                if ((c1 and 0x0F) != 0) return null
                out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
            } else if (isLast && pad == 1) {
                val c2 = decodeChar(ch2)
                if (c2 < 0 || ch3 != '=') return null
                // Non-canonical trailing bits check
                if ((c2 and 0x03) != 0) return null
                out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
                out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
            } else {
                val c2 = decodeChar(ch2)
                val c3 = decodeChar(ch3)
                if (c2 < 0 || c3 < 0) return null
                out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
                out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
                out[outIdx++] = (((c2 and 0x03) shl 6) or c3).toByte()
            }
            i += 4
        }
        return if (encode(out) == text) out else null
    }

    private fun decodeChar(ch: Char): Int {
        val code = ch.code
        return if (code in 0..127) DECODE_TABLE[code] else -1
    }
}

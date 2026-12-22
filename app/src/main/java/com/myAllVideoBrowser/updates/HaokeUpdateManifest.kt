package com.myAllVideoBrowser.updates

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone

/** Thrown on any envelope/signature/payload validation failure without leaking response internals. */
class HaokeUpdateValidationException : Exception("Update manifest rejected")

/** Runtime identity of the installed Android application. */
data class HaokeUpdateIdentity(
    val applicationId: String,
    val channel: String,
    val versionCode: Long,
    val certificateSha256: String,
    val sdk: Int,
    val abis: List<String>
) {
    /** Per-product, per-channel, per-signing-certificate storage namespace. */
    val storageKey: String
        get() = "haoke_updates_v1.$applicationId.$channel.${certificateSha256.take(16)}"
}

/** Validated published release metadata from a signed Android v1 update manifest. */
data class HaokeUpdateRelease(
    val releaseId: String,
    val softwareId: String,
    val versionCode: Long,
    val versionName: String,
    val publishedAtIso: String,
    val publishedAtEpochMs: Long,
    val notesZh: String,
    val notesEn: String,
    val pageUrl: String,
    val apkSha256: String,
    val certificateSha256: String,
    val sizeBytes: Long,
    val minSdk: Int,
    val abis: List<String>
) {
    fun isCompatible(identity: HaokeUpdateIdentity): Boolean =
        identity.sdk >= minSdk && abis.any { it in identity.abis }

    fun localizedNotes(preferChinese: Boolean): String =
        if (preferChinese) notesZh.ifBlank { notesEn } else notesEn.ifBlank { notesZh }

    internal fun canonicalFields(): List<Any> = listOf(
        releaseId,
        softwareId,
        versionCode,
        versionName,
        publishedAtIso,
        notesZh,
        notesEn,
        pageUrl,
        apkSha256,
        certificateSha256,
        sizeBytes,
        minSdk,
        abis.sorted()
    )
}

/** Validated Android v1 signed manifest. */
data class HaokeUpdateManifest(
    val revision: Long,
    val status: String,
    val expiresAtEpochMs: Long,
    val release: HaokeUpdateRelease?
) {
    /**
     * SHA-256 digest of business fields excluding `issuedAt` and `expiresAt`.
     * Allows legitimate manifest re-signing/expiry renewal at the same revision while
     * rejecting any silent content swap at that revision.
     */
    val contentDigest: String by lazy {
        val canonical = StrictJson.encode(listOf(status, release?.canonicalFields()))
        sha256Hex(canonical.toByteArray(StandardCharsets.UTF_8))
    }
}

/**
 * Cryptographic and semantic verifier for Haoke Android v1 signed update envelopes
 * (`GET https://haoke.org/api/client-updates/v1/{applicationId}/{channel}`).
 */
class HaokeUpdateManifestVerifier(
    trustedKeys: Map<String, ByteArray>,
    private val allowedIdentities: Set<Pair<String, String>>,
    private val expectedSoftwareId: String
) {
    private val keys: Map<String, ByteArray> = trustedKeys.mapValues { it.value.copyOf() }

    fun verify(
        envelopeBytes: ByteArray,
        identity: HaokeUpdateIdentity,
        nowEpochMs: Long
    ): HaokeUpdateManifest {
        try {
            requireValid(envelopeBytes.isNotEmpty() && envelopeBytes.size <= MAX_ENVELOPE_BYTES)
            val envelopeText = decodeUtf8Strict(envelopeBytes)
            val envelope = StrictJson.parseObject(envelopeText)

            requireValid(envelope["algorithm"] == "Ed25519")
            val keyId = requireText(envelope["keyId"], 120)
            val publicKeyBytes = keys[keyId]
            requireValid(publicKeyBytes != null && publicKeyBytes.size == ED25519_PUBLIC_KEY_BYTES)

            val payloadBytes = decodeCanonicalBase64(envelope["payload"], MAX_PAYLOAD_BYTES)
            val signatureBytes = decodeCanonicalBase64(envelope["signature"], ED25519_SIGNATURE_BYTES)
            requireValid(signatureBytes.size == ED25519_SIGNATURE_BYTES)

            // Verify Ed25519 signature over the exact decoded UTF-8 payload bytes before parsing JSON.
            requireValid(Ed25519Verifier.verify(publicKeyBytes!!, payloadBytes, signatureBytes))

            val payloadText = decodeUtf8Strict(payloadBytes)
            val p = StrictJson.parseObject(payloadText)

            requireValid(requireLong(p["schemaVersion"], 1L, 1L) == 1L)
            val appId = requireText(p["applicationId"], 160)
            val channel = requireText(p["channel"], 32)
            requireValid(appId == identity.applicationId && channel == identity.channel)
            requireValid((identity.applicationId to identity.channel) in allowedIdentities)

            val revision = requireLong(p["revision"], 0L)
            val issuedAtMs = parseStrictUtcIso(requireText(p["issuedAt"], 32))
            val expiresAtMs = parseStrictUtcIso(requireText(p["expiresAt"], 32))
            requireValid(issuedAtMs <= nowEpochMs + CLOCK_SKEW_MS)
            requireValid(expiresAtMs > nowEpochMs)
            requireValid(expiresAtMs > issuedAtMs)
            requireValid((expiresAtMs - issuedAtMs) <= MAX_VALIDITY_MS)

            val status = requireText(p["status"], 32)
            requireValid(status == STATUS_PUBLISHED || status == STATUS_WITHDRAWN || status == STATUS_NONE)

            val release: HaokeUpdateRelease? = if (status == STATUS_PUBLISHED) {
                requireValid(revision > 0L)
                val r = requireObject(p["release"])
                val releaseId = requireText(r["releaseId"], 80)
                val softwareId = requireText(r["softwareId"], 80)
                requireValid(SLUG_REGEX.matches(releaseId) && SLUG_REGEX.matches(softwareId))
                requireValid(softwareId == expectedSoftwareId)

                val pageUrlRaw = requireText(r["pageUrl"], 512)
                validatePageUrl(pageUrlRaw, softwareId, releaseId)

                val notes = requireObject(r["notes"])
                val notesZh = requireSafeNotesText(notes["zh"])
                val notesEn = requireSafeNotesText(notes["en"])

                val certificateSha256 = requireText(r["certificateSha256"], 64)
                val apkSha256 = requireText(r["apkSha256"], 64)
                requireValid(HASH_REGEX.matches(certificateSha256))
                requireValid(HASH_REGEX.matches(apkSha256))
                requireValid(certificateSha256 == identity.certificateSha256.lowercase())

                val abisRaw = r["abis"]
                requireValid(abisRaw is List<*> && abisRaw.isNotEmpty() && abisRaw.size <= 4)
                val abiList = (abisRaw as List<*>).map { requireText(it, 20) }
                requireValid(abiList.all { it in ALLOWED_ABIS } && abiList.toSet().size == abiList.size)

                val publishedAtIso = requireText(r["publishedAt"], 32)
                val publishedAtMs = parseStrictUtcIso(publishedAtIso)
                requireValid(publishedAtMs <= issuedAtMs + CLOCK_SKEW_MS)

                HaokeUpdateRelease(
                    releaseId = releaseId,
                    softwareId = softwareId,
                    versionCode = requireLong(r["versionCode"], 1L),
                    versionName = requireSafeSingleLineText(r["versionName"], 80),
                    publishedAtIso = publishedAtIso,
                    publishedAtEpochMs = publishedAtMs,
                    notesZh = notesZh,
                    notesEn = notesEn,
                    pageUrl = pageUrlRaw,
                    apkSha256 = apkSha256,
                    certificateSha256 = certificateSha256,
                    sizeBytes = requireLong(r["sizeBytes"], 1L),
                    minSdk = requireLong(r["minSdk"], 21L, 99L).toInt(),
                    abis = abiList
                )
            } else {
                requireValid(p["release"] == null)
                null
            }

            return HaokeUpdateManifest(
                revision = revision,
                status = status,
                expiresAtEpochMs = expiresAtMs,
                release = release
            )
        } catch (e: HaokeUpdateValidationException) {
            throw e
        } catch (_: Throwable) {
            throw HaokeUpdateValidationException()
        }
    }

    private fun validatePageUrl(urlRaw: String, softwareId: String, releaseId: String) {
        val uri = URI(urlRaw)
        val expectedPath = "/software/$softwareId/releases/$releaseId"
        requireValid(uri.scheme == "https")
        requireValid(uri.host == "haoke.org")
        requireValid(uri.port == -1)
        requireValid(uri.rawUserInfo == null)
        requireValid(uri.rawQuery == null)
        requireValid(uri.rawFragment == null)
        requireValid(uri.rawPath == expectedPath)
        requireValid(urlRaw == "https://haoke.org$expectedPath")
    }

    private fun decodeUtf8Strict(bytes: ByteArray): String {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return decoder.decode(ByteBuffer.wrap(bytes)).toString()
    }

    private fun decodeCanonicalBase64(value: Any?, maxBytes: Int): ByteArray {
        val maxChars = ((maxBytes + 2) / 3) * 4
        val text = requireText(value, maxChars)
        return StrictBase64.decodeCanonical(text, maxBytes)
            ?: throw HaokeUpdateValidationException()
    }

    private fun parseStrictUtcIso(text: String): Long {
        val match = ISO_UTC_REGEX.matchEntire(text)
        requireValid(match != null)
        val year = match!!.groupValues[1].toInt()
        val month = match.groupValues[2].toInt()
        val day = match.groupValues[3].toInt()
        val hour = match.groupValues[4].toInt()
        val minute = match.groupValues[5].toInt()
        val second = match.groupValues[6].toInt()
        val fracStr = match.groupValues[7]
        val millis = if (fracStr.isEmpty()) {
            0
        } else {
            fracStr.padEnd(3, '0').substring(0, 3).toInt()
        }

        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            isLenient = false
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, second)
            set(Calendar.MILLISECOND, millis)
        }
        val epochMs = cal.timeInMillis
        requireValid(cal.get(Calendar.YEAR) == year)
        requireValid(cal.get(Calendar.MONTH) == month - 1)
        requireValid(cal.get(Calendar.DAY_OF_MONTH) == day)
        requireValid(cal.get(Calendar.HOUR_OF_DAY) == hour)
        requireValid(cal.get(Calendar.MINUTE) == minute)
        requireValid(cal.get(Calendar.SECOND) == second)
        return epochMs
    }

    private fun requireValid(condition: Boolean) {
        if (!condition) throw HaokeUpdateValidationException()
    }

    private fun requireObject(value: Any?): Map<String, Any?> {
        requireValid(value is Map<*, *>)
        @Suppress("UNCHECKED_CAST")
        return value as Map<String, Any?>
    }

    private fun requireText(value: Any?, maxLen: Int): String {
        requireValid(value is String && value.isNotEmpty() && value.length <= maxLen)
        return value as String
    }

    private fun requireSafeSingleLineText(value: Any?, maxLen: Int): String {
        val text = requireText(value, maxLen)
        requireValid(text.none { it.code < 0x20 || it.code == 0x7F })
        return text
    }

    private fun requireSafeNotesText(value: Any?): String {
        val text = requireText(value, MAX_NOTES_CHARS)
        requireValid(text.none { ch ->
            val c = ch.code
            (c < 0x20 && ch != '\n' && ch != '\r' && ch != '\t') || c == 0x7F
        })
        return text
    }

    private fun requireLong(value: Any?, min: Long = 0L, max: Long = MAX_SAFE_JSON_INT): Long {
        val n = when (value) {
            is Long -> value
            is Int -> value.toLong()
            else -> throw HaokeUpdateValidationException()
        }
        requireValid(n in min..max)
        return n
    }

    companion object {
        const val MAX_ENVELOPE_BYTES = 65536
        const val MAX_PAYLOAD_BYTES = 32768
        const val MAX_NOTES_CHARS = 4000
        const val ED25519_PUBLIC_KEY_BYTES = 32
        const val ED25519_SIGNATURE_BYTES = 64
        const val CLOCK_SKEW_MS = 5L * 60L * 1000L
        const val MAX_VALIDITY_MS = 48L * 60L * 60L * 1000L
        const val STATUS_PUBLISHED = "published"
        const val STATUS_WITHDRAWN = "withdrawn"
        const val STATUS_NONE = "none"

        private const val MAX_SAFE_JSON_INT = 9007199254740991L
        private val SLUG_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$")
        private val HASH_REGEX = Regex("^[a-f0-9]{64}$")
        private val ISO_UTC_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d{1,6}))?Z$")
        private val ALLOWED_ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
    }
}

internal fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
}

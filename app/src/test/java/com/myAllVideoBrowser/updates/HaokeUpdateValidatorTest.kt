package com.myAllVideoBrowser.updates

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.concurrent.atomic.AtomicLong

class HaokeUpdateValidatorTest {

    private val testCert = "2634cbd6f8e2b791b666fef1cde457f95662387ea292320c69f9a56dfc33dc01"
    private val testApkHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val testSoftwareId = "5bf17fd7f443faef"
    private val testKeyId = "haoke-updates-test-key"

    private val baseIdentity = HaokeUpdateIdentity(
        applicationId = "com.myAllVideoBrowser",
        channel = "stable",
        versionCode = 570L,
        certificateSha256 = testCert,
        sdk = 31,
        abis = listOf("arm64-v8a", "armeabi-v7a")
    )

    private val nowMs = 1_797_950_000_000L // 2026-12-22T14:33:20Z
    private val issuedIso = "2026-12-22T14:00:00Z"
    private val expiresIso = "2026-12-24T12:00:00Z"
    private val publishedIso = "2026-12-22T13:30:00Z"

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    @Test
    fun rfc8032_officialTestVectors_verifyAndRejectBitFlip() {
        // RFC 8032 Section 7.1 TEST 1 (empty message)
        val pk1 = hexToBytes("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
        val sig1 = hexToBytes(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"
        )
        assertTrue(Ed25519Verifier.verify(pk1, ByteArray(0), sig1))

        val badSig1 = sig1.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertFalse(Ed25519Verifier.verify(pk1, ByteArray(0), badSig1))

        // RFC 8032 Section 7.1 TEST 2 (1-byte message 0x72)
        val pk2 = hexToBytes("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c")
        val sig2 = hexToBytes(
            "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da" +
                "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"
        )
        assertTrue(Ed25519Verifier.verify(pk2, byteArrayOf(0x72), sig2))
        assertFalse(Ed25519Verifier.verify(pk2, byteArrayOf(0x73), sig2))

        // RFC 8032 Section 7.1 TEST 3 (2-byte message 0xaf82)
        val pk3 = hexToBytes("fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025")
        val sig3 = hexToBytes(
            "6291d657deec24024827e69c3abe01a30ce548a284743a445e3680d7db5ac3ac" +
                "18ff9b538d16f290ae67f760984dc6594a7c15e9716ed28dc027beceea1ec40a"
        )
        assertTrue(Ed25519Verifier.verify(pk3, byteArrayOf(0xaf.toByte(), 0x82.toByte()), sig3))
    }

    private fun generateEd25519KeyPair(): Pair<KeyPair, ByteArray> {
        val kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val spki = kp.public.encoded
        // X.509 SubjectPublicKeyInfo for Ed25519 ends with the exact 32-byte raw public key
        val rawPub = spki.copyOfRange(spki.size - 32, spki.size)
        return kp to rawPub
    }

    private fun signEnvelope(
        kp: KeyPair,
        payloadMap: Map<String, Any?>,
        keyId: String = testKeyId,
        algorithm: String = "Ed25519"
    ): ByteArray {
        val payloadJson = StrictJson.encode(payloadMap)
        val payloadBytes = payloadJson.toByteArray(StandardCharsets.UTF_8)
        val signer = Signature.getInstance("Ed25519")
        signer.initSign(kp.private)
        signer.update(payloadBytes)
        val sigBytes = signer.sign()
        val envelope = mapOf(
            "algorithm" to algorithm,
            "keyId" to keyId,
            "payload" to StrictBase64.encode(payloadBytes),
            "signature" to StrictBase64.encode(sigBytes)
        )
        return StrictJson.encode(envelope).toByteArray(StandardCharsets.UTF_8)
    }

    private fun publishedPayload(
        revision: Long = 2L,
        versionCode: Long = 580L,
        versionName: String = "0.9.2.2.2-haoke.4",
        softwareId: String = testSoftwareId,
        releaseId: String = "rel-580",
        pageUrl: String = "https://haoke.org/software/$softwareId/releases/$releaseId",
        certSha256: String = testCert,
        minSdk: Long = 24L,
        abis: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
        issuedAt: String = issuedIso,
        expiresAt: String = expiresIso,
        notesZh: String = "修复已知问题并优化视觉体验",
        notesEn: String = "Bug fixes and UI polish"
    ): Map<String, Any?> = mapOf(
        "schemaVersion" to 1L,
        "applicationId" to "com.myAllVideoBrowser",
        "channel" to "stable",
        "revision" to revision,
        "issuedAt" to issuedAt,
        "expiresAt" to expiresAt,
        "status" to "published",
        "release" to mapOf(
            "releaseId" to releaseId,
            "softwareId" to softwareId,
            "versionCode" to versionCode,
            "versionName" to versionName,
            "publishedAt" to publishedIso,
            "notes" to mapOf("zh" to notesZh, "en" to notesEn),
            "pageUrl" to pageUrl,
            "apkSha256" to testApkHash,
            "certificateSha256" to certSha256,
            "sizeBytes" to 45_000_000L,
            "minSdk" to minSdk,
            "abis" to abis
        )
    )

    private fun newVerifier(rawPub: ByteArray): HaokeUpdateManifestVerifier =
        HaokeUpdateManifestVerifier(
            trustedKeys = mapOf(testKeyId to rawPub),
            allowedIdentities = setOf("com.myAllVideoBrowser" to "stable"),
            expectedSoftwareId = testSoftwareId
        )

    @Test
    fun verify_acceptsValidSignedPublishedManifest() {
        val (kp, pub) = generateEd25519KeyPair()
        val env = signEnvelope(kp, publishedPayload())
        val manifest = newVerifier(pub).verify(env, baseIdentity, nowMs)
        assertEquals(2L, manifest.revision)
        assertEquals("published", manifest.status)
        assertNotNull(manifest.release)
        assertEquals(580L, manifest.release!!.versionCode)
        assertEquals("https://haoke.org/software/$testSoftwareId/releases/rel-580", manifest.release!!.pageUrl)
    }

    @Test
    fun verify_rejectsTamperedSignatureUnknownKeyWrongCertAndBadUrl() {
        val (kp, pub) = generateEd25519KeyPair()
        val verifier = newVerifier(pub)

        // Tampered payload byte
        val validEnv = signEnvelope(kp, publishedPayload())
        val parsed = StrictJson.parseObject(String(validEnv, StandardCharsets.UTF_8)).toMutableMap()
        val origPayload = StrictBase64.decodeCanonical(parsed["payload"] as String, 32768)!!
        origPayload[origPayload.size - 2] = ' '.code.toByte()
        parsed["payload"] = StrictBase64.encode(origPayload)
        expectRejected { verifier.verify(StrictJson.encode(parsed).toByteArray(), baseIdentity, nowMs) }

        // Unknown keyId
        expectRejected { verifier.verify(signEnvelope(kp, publishedPayload(), keyId = "other-key"), baseIdentity, nowMs) }

        // Wrong signing cert
        expectRejected {
            verifier.verify(
                signEnvelope(kp, publishedPayload(certSha256 = "0".repeat(64))),
                baseIdentity,
                nowMs
            )
        }

        // Wrong host in pageUrl
        expectRejected {
            verifier.verify(
                signEnvelope(kp, publishedPayload(pageUrl = "https://evil.example/software/$testSoftwareId/releases/rel-580")),
                baseIdentity,
                nowMs
            )
        }

        // Expired manifest
        expectRejected {
            verifier.verify(
                signEnvelope(kp, publishedPayload(issuedAt = "2026-12-20T00:00:00Z", expiresAt = "2026-12-21T00:00:00Z")),
                baseIdentity,
                nowMs
            )
        }

        // Duplicate JSON keys rejected
        expectRejected {
            StrictJson.parseObject("""{"a":1,"a":2}""")
        }
    }

    @Test
    fun service_enforcesRollbackGuardDebounceSnoozeIgnoreAndPresentRollback() = runBlocking {
        val (kp, pub) = generateEd25519KeyPair()
        val verifier = newVerifier(pub)
        val clock = AtomicLong(nowMs)
        val mem = LinkedHashMap<String, String>()
        val store = object : HaokeUpdateStore {
            override fun read(key: String): String? = mem[key]
            override fun write(key: String, value: String): Boolean {
                mem[key] = value
                return true
            }
        }

        var currentEnvelope = signEnvelope(kp, publishedPayload(revision = 5L, versionCode = 580L))
        val service = HaokeUpdateService(
            identity = baseIdentity,
            verifier = verifier,
            store = store,
            fetch = { currentEnvelope },
            clockMs = { clock.get() }
        )

        // 1. Initial automatic check finds available release
        val r1 = service.check(manual = false)
        assertEquals(HaokeUpdateCheckStatus.AVAILABLE, r1.status)
        assertEquals(580L, r1.release?.versionCode)

        // 2. Immediate second automatic check hits 1-minute debounce
        val rDebounced = service.check(manual = false)
        assertEquals(HaokeUpdateCheckStatus.SKIPPED, rDebounced.status)
        assertTrue((rDebounced.retryAfterMs ?: 0L) > 0L)

        // 3. present() rolls back promptedVersion if show() throws
        try {
            service.present(r1, automatic = true, canPresent = { true }, show = { error("window lost") })
            fail("Expected exception")
        } catch (_: IllegalStateException) {
            // expected
        }
        clock.addAndGet(61_000L)
        val rAfterRollback = service.check(manual = false)
        assertEquals(HaokeUpdateCheckStatus.AVAILABLE, rAfterRollback.status)

        // 4. present() succeeds and suppresses automatic repeat; Later snoozes 24h and re-arms after 24h
        assertTrue(service.present(rAfterRollback, automatic = true, canPresent = { true }, show = {}))
        assertTrue(service.snooze(rAfterRollback.release!!))

        clock.addAndGet(61_000L)
        assertEquals(HaokeUpdateCheckStatus.SKIPPED, service.check(manual = false).status)

        clock.addAndGet(HaokeUpdateService.SNOOZE_DURATION_MS)
        assertEquals(HaokeUpdateCheckStatus.AVAILABLE, service.check(manual = false).status)

        // 5. Ignore suppresses automatic checks forever, while manual check still succeeds
        // Also verifies legitimate same-revision expiry renewal (same contentDigest, fresh window)
        assertTrue(service.ignore(rAfterRollback.release!!))
        clock.addAndGet(HaokeUpdateService.SNOOZE_DURATION_MS)
        currentEnvelope = signEnvelope(
            kp,
            publishedPayload(
                revision = 5L,
                versionCode = 580L,
                issuedAt = "2026-12-24T12:00:00Z",
                expiresAt = "2026-12-26T10:00:00Z"
            )
        )
        assertEquals(HaokeUpdateCheckStatus.SKIPPED, service.check(manual = false).status)
        assertEquals(HaokeUpdateCheckStatus.AVAILABLE, service.check(manual = true).status)

        // 6. Rollback to lower revision is rejected as INVALID even on manual check
        currentEnvelope = signEnvelope(
            kp,
            publishedPayload(
                revision = 4L,
                versionCode = 580L,
                issuedAt = "2026-12-24T12:00:00Z",
                expiresAt = "2026-12-26T10:00:00Z"
            )
        )
        assertEquals(HaokeUpdateCheckStatus.INVALID, service.check(manual = true).status)

        // 7. Same revision with modified notes (content swap) is rejected as INVALID
        currentEnvelope = signEnvelope(
            kp,
            publishedPayload(
                revision = 5L,
                versionCode = 580L,
                notesZh = "恶意篡改内容",
                issuedAt = "2026-12-24T12:00:00Z",
                expiresAt = "2026-12-26T10:00:00Z"
            )
        )
        assertEquals(HaokeUpdateCheckStatus.INVALID, service.check(manual = true).status)

        // 8. Incompatible ABI rejected as INCOMPATIBLE
        currentEnvelope = signEnvelope(
            kp,
            publishedPayload(
                revision = 6L,
                versionCode = 590L,
                abis = listOf("x86_64"),
                issuedAt = "2026-12-24T12:00:00Z",
                expiresAt = "2026-12-26T10:00:00Z"
            )
        )
        assertEquals(HaokeUpdateCheckStatus.INCOMPATIBLE, service.check(manual = true).status)
    }

    private fun expectRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected validation failure")
        } catch (_: HaokeUpdateValidationException) {
            // expected
        } catch (_: IllegalArgumentException) {
            // expected for StrictJson duplicate key test
        }
    }
}

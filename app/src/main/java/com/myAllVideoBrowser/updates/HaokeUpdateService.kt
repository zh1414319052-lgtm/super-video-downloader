package com.myAllVideoBrowser.updates

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/** Storage abstraction scoped by [HaokeUpdateIdentity.storageKey]. */
interface HaokeUpdateStore {
    fun read(key: String): String?
    fun write(key: String, value: String): Boolean
}

/** Cooperative cancellation handle for in-flight HTTP fetches. */
class HaokeUpdateCancellation {
    private val cancelled = AtomicBoolean(false)
    @Volatile
    var onCancel: (() -> Unit)? = null

    val isCancelled: Boolean get() = cancelled.get()

    fun cancel() {
        if (cancelled.compareAndSet(false, true)) {
            runCatching { onCancel?.invoke() }
        }
    }
}

enum class HaokeUpdateCheckStatus {
    AVAILABLE,
    CURRENT,
    SKIPPED,
    CANCELLED,
    INVALID,
    UNAVAILABLE,
    INCOMPATIBLE,
    UNSUPPORTED
}

data class HaokeUpdateCheckResult(
    val status: HaokeUpdateCheckStatus,
    val release: HaokeUpdateRelease? = null,
    val expiresAtEpochMs: Long? = null,
    val retryAfterMs: Long? = null
)

/**
 * Single-flight, rollback-checked Haoke Android v1 client update service.
 */
class HaokeUpdateService(
    val identity: HaokeUpdateIdentity,
    private val verifier: HaokeUpdateManifestVerifier,
    private val store: HaokeUpdateStore,
    private val fetch: suspend (HaokeUpdateCancellation) -> ByteArray,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val flightLock = Any()
    private var inFlight: CompletableDeferred<HaokeUpdateCheckResult>? = null
    private var inFlightCancel: HaokeUpdateCancellation? = null
    private var inFlightAutomatic: Boolean = false

    private val storeMutex = Mutex()

    suspend fun check(manual: Boolean = false): HaokeUpdateCheckResult {
        while (true) {
            var existing: CompletableDeferred<HaokeUpdateCheckResult>? = null
            var created: CompletableDeferred<HaokeUpdateCheckResult>? = null
            var token: HaokeUpdateCancellation? = null

            synchronized(flightLock) {
                val cur = inFlight
                if (cur != null) {
                    if (manual) {
                        inFlightAutomatic = false
                    }
                    existing = cur
                } else {
                    val d = CompletableDeferred<HaokeUpdateCheckResult>()
                    val t = HaokeUpdateCancellation()
                    inFlight = d
                    inFlightCancel = t
                    inFlightAutomatic = !manual
                    created = d
                    token = t
                }
            }

            if (existing != null) {
                val res = existing.await()
                if (manual && (res.status == HaokeUpdateCheckStatus.SKIPPED || res.status == HaokeUpdateCheckStatus.CANCELLED)) {
                    continue
                }
                return res
            }

            val result = try {
                runCheck(manual, token!!)
            } finally {
                synchronized(flightLock) {
                    if (inFlight === created) {
                        inFlight = null
                        inFlightCancel = null
                        inFlightAutomatic = false
                    }
                }
            }
            created!!.complete(result)
            return result
        }
    }

    fun cancelAutomatic() {
        val token = synchronized(flightLock) {
            if (inFlightAutomatic) inFlightCancel else null
        }
        token?.cancel()
    }

    private suspend fun runCheck(manual: Boolean, token: HaokeUpdateCancellation): HaokeUpdateCheckResult {
        return try {
            val now = clockMs()
            val initialState = storeMutex.withLock { readState() }
            val lastCheckAt = initialState["lastCheckAt"] as? Long
            val elapsed = if (lastCheckAt != null) now - lastCheckAt else null
            if (!manual && elapsed != null && elapsed >= 0L && elapsed < AUTOMATIC_INTERVAL_MS) {
                return HaokeUpdateCheckResult(
                    status = HaokeUpdateCheckStatus.SKIPPED,
                    retryAfterMs = AUTOMATIC_INTERVAL_MS - elapsed
                )
            }

            updateState { state ->
                state.remove("lastAttempt")
                state["lastCheckAt"] = now
            }
            if (token.isCancelled) return HaokeUpdateCheckResult(HaokeUpdateCheckStatus.CANCELLED)

            val envelopeBytes = fetch(token)
            if (token.isCancelled) return HaokeUpdateCheckResult(HaokeUpdateCheckStatus.CANCELLED)

            val manifest = verifier.verify(envelopeBytes, identity = identity, nowEpochMs = clockMs())
            if (token.isCancelled) return HaokeUpdateCheckResult(HaokeUpdateCheckStatus.CANCELLED)

            updateState { state ->
                val prevRevision = (state["revision"] as? Long) ?: -1L
                val prevDigest = state["digest"] as? String
                if (manifest.revision < prevRevision ||
                    (manifest.revision == prevRevision && prevDigest != manifest.contentDigest)
                ) {
                    throw HaokeUpdateValidationException()
                }
                state["revision"] = manifest.revision
                state["digest"] = manifest.contentDigest
            }
            if (token.isCancelled) return HaokeUpdateCheckResult(HaokeUpdateCheckStatus.CANCELLED)

            val release = manifest.release
            if (release == null || release.versionCode <= identity.versionCode) {
                return HaokeUpdateCheckResult(HaokeUpdateCheckStatus.CURRENT)
            }
            if (!release.isCompatible(identity)) {
                return HaokeUpdateCheckResult(HaokeUpdateCheckStatus.INCOMPATIBLE)
            }

            val postState = storeMutex.withLock { readState() }
            if (!manual && isSuppressed(postState, release)) {
                return HaokeUpdateCheckResult(HaokeUpdateCheckStatus.SKIPPED)
            }

            HaokeUpdateCheckResult(
                status = HaokeUpdateCheckStatus.AVAILABLE,
                release = release,
                expiresAtEpochMs = manifest.expiresAtEpochMs
            )
        } catch (_: HaokeUpdateValidationException) {
            HaokeUpdateCheckResult(HaokeUpdateCheckStatus.INVALID)
        } catch (_: Throwable) {
            HaokeUpdateCheckResult(
                if (token.isCancelled) HaokeUpdateCheckStatus.CANCELLED else HaokeUpdateCheckStatus.UNAVAILABLE
            )
        }
    }

    suspend fun ignore(release: HaokeUpdateRelease): Boolean = runCatching {
        updateState { state ->
            state["ignoredVersion"] = release.versionCode
            state.remove("snoozedVersion")
            state.remove("snoozeUntil")
        }
        true
    }.getOrDefault(false)

    suspend fun snooze(release: HaokeUpdateRelease): Boolean = runCatching {
        updateState { state ->
            state["snoozedVersion"] = release.versionCode
            state["snoozeUntil"] = clockMs() + SNOOZE_DURATION_MS
        }
        true
    }.getOrDefault(false)

    suspend fun present(
        result: HaokeUpdateCheckResult,
        automatic: Boolean,
        canPresent: () -> Boolean,
        show: () -> Unit
    ): Boolean = storeMutex.withLock {
        val release = result.release ?: return@withLock false
        val expiresAt = result.expiresAtEpochMs ?: return@withLock false
        fun ready(): Boolean = canPresent() && expiresAt > clockMs()
        if (!ready()) return@withLock false

        val state = runCatching { readState() }.getOrNull() ?: return@withLock false
        if (automatic && isSuppressed(state, release)) return@withLock false

        val previous = LinkedHashMap(state)
        state["promptedVersion"] = release.versionCode
        state.remove("snoozedVersion")
        state.remove("snoozeUntil")
        if (!writeState(state)) return@withLock false

        if (!ready()) {
            writeState(previous)
            return@withLock false
        }
        try {
            show()
        } catch (t: Throwable) {
            writeState(previous)
            throw t
        }
        true
    }

    private fun isSuppressed(state: Map<String, Any?>, release: HaokeUpdateRelease): Boolean {
        val version = release.versionCode
        if (state["ignoredVersion"] == version) return true
        val snoozedVersion = state["snoozedVersion"] as? Long
        val snoozeUntil = (state["snoozeUntil"] as? Long) ?: 0L
        if (snoozedVersion == null || snoozedVersion == version) {
            if (snoozeUntil > clockMs()) return true
            if (snoozedVersion == version && snoozeUntil > 0L) return false
        }
        return state["promptedVersion"] == version
    }

    private suspend fun updateState(mutate: (MutableMap<String, Any?>) -> Unit) {
        storeMutex.withLock {
            val state = readState()
            mutate(state)
            check(writeState(state)) { "Update state persistence failed" }
        }
    }

    private fun readState(): MutableMap<String, Any?> {
        val raw = store.read(identity.storageKey) ?: return LinkedHashMap()
        val parsed = StrictJson.parseObject(raw)
        val result = LinkedHashMap<String, Any?>(parsed)
        for (key in INT_STATE_KEYS) {
            if (result.containsKey(key)) {
                val v = result[key]
                require(v is Long && v >= 0L) { "Invalid persisted integer field: $key" }
            }
        }
        if (result.containsKey("revision")) {
            val digest = result["digest"]
            require(digest is String && DIGEST_REGEX.matches(digest)) {
                "Invalid persisted checkpoint digest"
            }
        }
        return result
    }

    private fun writeState(state: Map<String, Any?>): Boolean =
        store.write(identity.storageKey, StrictJson.encode(state))

    companion object {
        const val AUTOMATIC_INTERVAL_MS = 60_000L
        const val SNOOZE_DURATION_MS = 24L * 60L * 60L * 1000L
        private val INT_STATE_KEYS = setOf(
            "revision",
            "lastAttempt",
            "lastCheckAt",
            "promptedVersion",
            "ignoredVersion",
            "snoozedVersion",
            "snoozeUntil"
        )
        private val DIGEST_REGEX = Regex("^[0-9a-f]{64}$")
    }
}

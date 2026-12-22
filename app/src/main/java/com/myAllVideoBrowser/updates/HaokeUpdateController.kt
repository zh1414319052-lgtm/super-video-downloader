package com.myAllVideoBrowser.updates

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.pm.PackageInfoCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.ui.main.home.MainActivity
import com.myAllVideoBrowser.util.AppLanguageHelper
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android Views lifecycle and dialog controller for Haoke Signed Client Updates (v1).
 *
 * - Compiles the verified SuperX Haoke catalog record (`5bf17fd7f443faef`), pinned official
 *   Ed25519 public key, and shared official release signing certificate SHA-256 fingerprint.
 * - Executes quiet foreground checks when settled on Home with 1-minute debounce and up to 2
 *   bounded foreground retries (1m, then 5m), cancelling immediately when backgrounded or leaving Home.
 * - Exposes explicit manual checks from Settings and About.
 * - Opens verified `https://haoke.org/software/5bf17fd7f443faef/releases/{releaseId}` in-app via
 *   this browser's own package/tab (browser-product rule), with zero APK downloader, zero new
 *   permissions, zero background services, and zero device identifiers or telemetry.
 */
object HaokeUpdateController {

    const val SOFTWARE_ID = "5bf17fd7f443faef"
    const val STABLE_APPLICATION_ID = "com.myAllVideoBrowser"
    const val STABLE_CERTIFICATE_SHA256 =
        "2634cbd6f8e2b791b666fef1cde457f95662387ea292320c69f9a56dfc33dc01"
    const val PINNED_KEY_ID = "haoke-updates-000ef7a45a5a58d5"
    const val PINNED_PUBLIC_KEY_BASE64 = "+8cSV1C+t+6GipgPi3a2zjZ4T3W/Z+tZDKzzO4tQXOY="

    private const val PREFS_NAME = "haoke_client_updates_v1"
    private const val SETTLE_DELAY_MS = 450L
    private const val RETRY_DELAY_FIRST_MS = 60_000L
    private const val RETRY_DELAY_SECOND_MS = 5L * 60_000L
    private const val MAX_SESSION_RETRIES = 2
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 12_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile private var cachedService: HaokeUpdateService? = null
    @Volatile private var foregroundEligible: Boolean = false
    @Volatile private var appResumed: Boolean = false
    private var foregroundGeneration: Long = 0L
    private var retryCountThisVisit: Int = 0
    private var activeAutoJob: Job? = null
    private var activeDialogRef: WeakReference<AlertDialog>? = null
    private var hostActivityRef: WeakReference<MainActivity>? = null

    fun onForegroundHomeStateChanged(
        activity: MainActivity?,
        isEligible: Boolean,
        isResumed: Boolean
    ) {
        appResumed = isResumed
        if (activity != null) {
            hostActivityRef = WeakReference(activity)
        }
        if (isEligible && isResumed && activity != null) {
            if (foregroundEligible && activeAutoJob?.isActive == true) return
            foregroundEligible = true
            foregroundGeneration++
            retryCountThisVisit = 0
            scheduleAutomaticCheck(
                appContext = activity.applicationContext,
                generation = foregroundGeneration,
                delayMs = SETTLE_DELAY_MS
            )
        } else {
            foregroundEligible = false
            foregroundGeneration++
            activeAutoJob?.cancel()
            activeAutoJob = null
            cachedService?.cancelAutomatic()
        }
    }

    fun checkManually(activity: Activity) {
        val appContext = activity.applicationContext
        val activityRef = WeakReference(activity)
        val service = getOrCreateService(appContext)
        if (service == null) {
            Log.i("HaokeUpdate", "manual: UNSUPPORTED")
            Toast.makeText(activity, R.string.haoke_update_unsupported, Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(activity, R.string.haoke_update_checking, Toast.LENGTH_SHORT).show()
        scope.launch {
            val result = withContext(Dispatchers.IO) { service.check(manual = true) }
            Log.i("HaokeUpdate", "manual: ${result.status.name}")
            val host = activityRef.get()
            if (host == null || host.isFinishing || host.isDestroyed) return@launch
            when (result.status) {
                HaokeUpdateCheckStatus.AVAILABLE -> {
                    val shown = service.present(
                        result = result,
                        automatic = false,
                        canPresent = { !host.isFinishing && !host.isDestroyed && !isDialogShowing() },
                        show = { showUpdateDialog(host, result.release!!, service) }
                    )
                    if (!shown && !isDialogShowing()) {
                        Toast.makeText(host, R.string.haoke_update_unavailable, Toast.LENGTH_LONG).show()
                    }
                }
                HaokeUpdateCheckStatus.CURRENT ->
                    Toast.makeText(host, R.string.haoke_update_current, Toast.LENGTH_SHORT).show()
                HaokeUpdateCheckStatus.INCOMPATIBLE ->
                    Toast.makeText(host, R.string.haoke_update_incompatible, Toast.LENGTH_LONG).show()
                HaokeUpdateCheckStatus.INVALID ->
                    Toast.makeText(host, R.string.haoke_update_invalid, Toast.LENGTH_LONG).show()
                HaokeUpdateCheckStatus.UNSUPPORTED ->
                    Toast.makeText(host, R.string.haoke_update_unsupported, Toast.LENGTH_LONG).show()
                HaokeUpdateCheckStatus.UNAVAILABLE,
                HaokeUpdateCheckStatus.CANCELLED,
                HaokeUpdateCheckStatus.SKIPPED ->
                    Toast.makeText(host, R.string.haoke_update_unavailable, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun scheduleAutomaticCheck(appContext: Context, generation: Long, delayMs: Long) {
        activeAutoJob?.cancel()
        activeAutoJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            if (generation != foregroundGeneration || !foregroundEligible || !appResumed) return@launch
            if (isDialogShowing()) return@launch
            val service = getOrCreateService(appContext)
            if (service == null) {
                Log.i("HaokeUpdate", "automatic: UNSUPPORTED")
                return@launch
            }
            val result = withContext(Dispatchers.IO) { service.check(manual = false) }
            Log.i("HaokeUpdate", "automatic: ${result.status.name}")
            if (generation != foregroundGeneration || !foregroundEligible || !appResumed) return@launch
            when (result.status) {
                HaokeUpdateCheckStatus.AVAILABLE -> {
                    val host = hostActivityRef?.get() ?: return@launch
                    service.present(
                        result = result,
                        automatic = true,
                        canPresent = {
                            generation == foregroundGeneration &&
                                foregroundEligible &&
                                appResumed &&
                                host.isHomeSettledWithoutOverlays() &&
                                !isDialogShowing()
                        },
                        show = { showUpdateDialog(host, result.release!!, service) }
                    )
                }
                HaokeUpdateCheckStatus.UNAVAILABLE,
                HaokeUpdateCheckStatus.INVALID -> {
                    maybeScheduleRetry(appContext, generation, minDelayMs = null)
                }
                HaokeUpdateCheckStatus.SKIPPED -> {
                    val retryAfter = result.retryAfterMs
                    if (retryAfter != null && retryAfter > 0L) {
                        maybeScheduleRetry(appContext, generation, minDelayMs = retryAfter)
                    }
                }
                HaokeUpdateCheckStatus.CURRENT,
                HaokeUpdateCheckStatus.INCOMPATIBLE,
                HaokeUpdateCheckStatus.CANCELLED,
                HaokeUpdateCheckStatus.UNSUPPORTED -> Unit
            }
        }
    }

    private fun maybeScheduleRetry(appContext: Context, generation: Long, minDelayMs: Long?) {
        if (generation != foregroundGeneration || !foregroundEligible || !appResumed) return
        if (retryCountThisVisit >= MAX_SESSION_RETRIES) return
        val baseDelay =
            if (retryCountThisVisit == 0) RETRY_DELAY_FIRST_MS else RETRY_DELAY_SECOND_MS
        val delayMs = if (minDelayMs != null) maxOf(minDelayMs, 1000L) else baseDelay
        retryCountThisVisit++
        scheduleAutomaticCheck(appContext, generation, delayMs)
    }

    private fun isDialogShowing(): Boolean {
        return activeDialogRef?.get()?.isShowing == true
    }

    private fun showUpdateDialog(
        activity: Activity,
        release: HaokeUpdateRelease,
        service: HaokeUpdateService
    ) {
        val preferZh = AppLanguageHelper.resolveSystemTargetLocale() == AppLanguageHelper.SIMPLIFIED_CHINESE
        val notes = release.localizedNotes(preferZh)
        val body = activity.getString(R.string.haoke_update_dialog_body, release.versionName, notes)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setIcon(R.drawable.ic_system_update_24)
            .setTitle(activity.getString(R.string.haoke_update_dialog_title, release.versionName))
            .setMessage(body)
            .setPositiveButton(R.string.haoke_update_action_view) { d, _ ->
                d.dismiss()
                openVerifiedReleasePage(activity, release.pageUrl)
            }
            .setNeutralButton(R.string.haoke_update_action_later) { d, _ ->
                d.dismiss()
                scope.launch(Dispatchers.IO) { service.snooze(release) }
            }
            .setNegativeButton(R.string.haoke_update_action_ignore) { d, _ ->
                d.dismiss()
                scope.launch(Dispatchers.IO) { service.ignore(release) }
            }
            .create()

        dialog.setOnDismissListener {
            if (activeDialogRef?.get() === dialog) {
                activeDialogRef = null
            }
        }
        activeDialogRef = WeakReference(dialog)
        dialog.show()
    }

    /**
     * Browser-product rule: open verified Haoke release page inside this browser's own tab/package
     * rather than triggering an ambiguous browser chooser loop.
     */
    private fun openVerifiedReleasePage(activity: Activity, verifiedUrl: String) {
        if (activity is MainActivity) {
            activity.openUrlInAppTab(verifiedUrl)
            return
        }
        val openedSelf = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(verifiedUrl)).apply {
                setPackage(activity.packageName)
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            activity.startActivity(intent)
        }.isSuccess
        if (!openedSelf) {
            val openedFallback = runCatching {
                activity.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(verifiedUrl)).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                    }
                )
            }.isSuccess
            if (!openedFallback) {
                Toast.makeText(activity, R.string.open_link_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun getOrCreateService(appContext: Context): HaokeUpdateService? {
        cachedService?.let { return it }
        val created = buildService(appContext) ?: return null
        cachedService = created
        return created
    }

    private fun buildService(appContext: Context): HaokeUpdateService? = runCatching {
        val identity = readInstalledIdentity(appContext) ?: return null
        val publicKeyBytes = StrictBase64.decodeCanonical(
            PINNED_PUBLIC_KEY_BASE64,
            HaokeUpdateManifestVerifier.ED25519_PUBLIC_KEY_BYTES
        ) ?: return null
        val verifier = HaokeUpdateManifestVerifier(
            trustedKeys = mapOf(PINNED_KEY_ID to publicKeyBytes),
            allowedIdentities = setOf(STABLE_APPLICATION_ID to "stable"),
            expectedSoftwareId = SOFTWARE_ID
        )
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val store = object : HaokeUpdateStore {
            override fun read(key: String): String? = prefs.getString(key, null)
            override fun write(key: String, value: String): Boolean =
                prefs.edit().putString(key, value).commit()
        }
        HaokeUpdateService(
            identity = identity,
            verifier = verifier,
            store = store,
            fetch = { token -> fetchEnvelopeBytes(identity, token) }
        )
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun readInstalledIdentity(context: Context): HaokeUpdateIdentity? {
        val pkgName = context.packageName
        if (pkgName != STABLE_APPLICATION_ID) return null
        val channel = "stable"
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
        }
        val versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo)
        if (versionCode <= 0L) return null

        val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return null
            val signer = signingInfo.apkContentsSigners?.firstOrNull()
                ?: signingInfo.signingCertificateHistory?.lastOrNull()
                ?: return null
            signer.toByteArray()
        } else {
            pkgInfo.signatures?.firstOrNull()?.toByteArray() ?: return null
        }
        val certSha256 = MessageDigest.getInstance("SHA-256").digest(certBytes)
            .joinToString("") { "%02x".format(it) }

        if (certSha256 != STABLE_CERTIFICATE_SHA256) {
            return null
        }

        return HaokeUpdateIdentity(
            applicationId = pkgName,
            channel = channel,
            versionCode = versionCode,
            certificateSha256 = certSha256,
            sdk = Build.VERSION.SDK_INT,
            abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        )
    }

    private fun fetchEnvelopeBytes(
        identity: HaokeUpdateIdentity,
        token: HaokeUpdateCancellation
    ): ByteArray {
        if (token.isCancelled) throw IOException("Cancelled")
        val endpoint =
            "https://haoke.org/api/client-updates/v1/${identity.applicationId}/${identity.channel}"
        val connection = (URL(endpoint).openConnection() as HttpsURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
        }
        token.onCancel = { runCatching { connection.disconnect() } }
        return try {
            if (token.isCancelled) throw IOException("Cancelled")
            val code = connection.responseCode
            val contentType = connection.contentType?.lowercase()?.substringBefore(';')?.trim()
            val contentLength = connection.contentLengthLong
            if (code != 200 ||
                contentType != "application/json" ||
                contentLength > HaokeUpdateManifestVerifier.MAX_ENVELOPE_BYTES
            ) {
                throw IOException("Update service unavailable")
            }
            val buffer = ByteArray(4096)
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                while (true) {
                    if (token.isCancelled) throw IOException("Cancelled")
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (out.size() + read > HaokeUpdateManifestVerifier.MAX_ENVELOPE_BYTES) {
                        throw IOException("Envelope size exceeded")
                    }
                    out.write(buffer, 0, read)
                }
            }
            out.toByteArray()
        } finally {
            token.onCancel = null
            runCatching { connection.disconnect() }
        }
    }
}

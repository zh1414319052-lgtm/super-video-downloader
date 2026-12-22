package com.myAllVideoBrowser.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.myAllVideoBrowser.di.qualifier.ApplicationContext
import com.myAllVideoBrowser.util.AppLogger
import org.json.JSONObject
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaybackStateRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    companion object {
        const val PREFS_NAME = "playback_state_prefs"
        const val KEY_VIDEO_URL = "video_url"
        const val KEY_VIDEO_POSITION = "video_position"
        const val KEY_IS_PLAYING = "is_playing"
        const val KEY_VIDEO_TITLE = "video_title"
        private const val KEY_RESUME_MAP_JSON = "resume_positions_json"
        private const val MAX_RESUME_ENTRIES = 200
        private const val MIN_RESUME_MS = 3_000L
        private const val COMPLETION_RATIO = 0.95

        fun formatTimeMs(milliseconds: Long): String {
            if (milliseconds <= 0L) return "00:00"
            val totalSeconds = milliseconds / 1000L
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val resumeLock = Any()
    private val resumeRecords = LinkedHashMap<String, ResumeRecord>()

    private val _playbackState = MutableLiveData<PlaybackState>()
    val playbackState: LiveData<PlaybackState> = _playbackState

    private val _isServiceRunning = MutableLiveData<Boolean>(false)
    val isServiceRunning: LiveData<Boolean> = _isServiceRunning

    init {
        loadSavedState()
        loadResumeRecords()
    }

    fun updatePlaybackState(
        videoUrl: Uri? = null,
        position: Long = 0,
        isPlaying: Boolean = false,
        title: String? = null
    ) {
        val currentState = _playbackState.value ?: PlaybackState()

        val newState = currentState.copy(
            videoUrl = videoUrl ?: currentState.videoUrl,
            position = position,
            isPlaying = isPlaying,
            title = title ?: currentState.title
        )

        _playbackState.postValue(newState)
        saveState(newState)
    }

    fun setServiceRunning(running: Boolean) {
        _isServiceRunning.postValue(running)
    }

    fun getCurrentState(): PlaybackState {
        return _playbackState.value ?: PlaybackState()
    }

    fun saveResumePosition(mediaKey: String, positionMs: Long, durationMs: Long) {
        if (mediaKey.isBlank()) return
        synchronized(resumeLock) {
            val isNearEnd = durationMs > MIN_RESUME_MS &&
                positionMs >= (durationMs * COMPLETION_RATIO).toLong()
            if (positionMs < MIN_RESUME_MS || isNearEnd) {
                if (resumeRecords.remove(mediaKey) != null) {
                    persistResumeRecordsLocked()
                }
                return
            }
            resumeRecords[mediaKey] = ResumeRecord(
                positionMs = positionMs,
                durationMs = durationMs.coerceAtLeast(0L),
                updatedAt = System.currentTimeMillis()
            )
            trimResumeRecordsLocked()
            persistResumeRecordsLocked()
        }
    }

    fun getResumeRecord(mediaKey: String): ResumeRecord? {
        if (mediaKey.isBlank()) return null
        synchronized(resumeLock) {
            return resumeRecords[mediaKey]
        }
    }

    fun getResumePosition(mediaKey: String): Long {
        return getResumeRecord(mediaKey)?.positionMs ?: 0L
    }

    fun removeResumePosition(mediaKey: String) {
        if (mediaKey.isBlank()) return
        synchronized(resumeLock) {
            if (resumeRecords.remove(mediaKey) != null) {
                persistResumeRecordsLocked()
            }
        }
    }

    private fun trimResumeRecordsLocked() {
        if (resumeRecords.size <= MAX_RESUME_ENTRIES) return
        val sortedKeys = resumeRecords.entries
            .sortedByDescending { it.value.updatedAt }
            .take(MAX_RESUME_ENTRIES)
            .map { it.key }
            .toSet()
        val iterator = resumeRecords.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().key !in sortedKeys) {
                iterator.remove()
            }
        }
    }

    private fun loadResumeRecords() {
        val raw = prefs.getString(KEY_RESUME_MAP_JSON, null) ?: return
        synchronized(resumeLock) {
            try {
                val root = JSONObject(raw)
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val obj = root.optJSONObject(key) ?: continue
                    val pos = obj.optLong("pos", 0L)
                    val dur = obj.optLong("dur", 0L)
                    val ts = obj.optLong("ts", 0L)
                    if (pos >= MIN_RESUME_MS) {
                        resumeRecords[key] = ResumeRecord(pos, dur, ts)
                    }
                }
            } catch (e: Throwable) {
                AppLogger.e("Failed to load resume records: ${e.message}")
            }
        }
    }

    private fun persistResumeRecordsLocked() {
        try {
            val root = JSONObject()
            for ((key, record) in resumeRecords) {
                val obj = JSONObject().apply {
                    put("pos", record.positionMs)
                    put("dur", record.durationMs)
                    put("ts", record.updatedAt)
                }
                root.put(key, obj)
            }
            prefs.edit().putString(KEY_RESUME_MAP_JSON, root.toString()).apply()
        } catch (e: Throwable) {
            AppLogger.e("Failed to persist resume records: ${e.message}")
        }
    }

    private fun saveState(state: PlaybackState) {
        prefs.edit().apply {
            putString(KEY_VIDEO_URL, state.videoUrl?.toString())
            putLong(KEY_VIDEO_POSITION, state.position)
            putBoolean(KEY_IS_PLAYING, state.isPlaying)
            putString(KEY_VIDEO_TITLE, state.title)
            apply()
        }
    }

    private fun loadSavedState() {
        val videoUrl = prefs.getString(KEY_VIDEO_URL, null)?.let { Uri.parse(it) }
        val position = prefs.getLong(KEY_VIDEO_POSITION, 0)
        val isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false)
        val title = prefs.getString(KEY_VIDEO_TITLE, "") ?: ""

        val savedState = PlaybackState(
            videoUrl = videoUrl,
            position = position,
            isPlaying = isPlaying,
            title = title
        )

        _playbackState.value = savedState
        AppLogger.d("Loaded saved playback state: $savedState")
    }

    fun clearState() {
        synchronized(resumeLock) {
            resumeRecords.clear()
        }
        prefs.edit().clear().apply()
        _playbackState.value = PlaybackState()
        AppLogger.d("Playback state cleared")
    }

    data class ResumeRecord(
        val positionMs: Long,
        val durationMs: Long,
        val updatedAt: Long
    )

    data class PlaybackState(
        val videoUrl: Uri? = null,
        val position: Long = 0,
        val isPlaying: Boolean = false,
        val title: String = ""
    )
}

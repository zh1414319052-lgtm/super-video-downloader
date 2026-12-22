package com.myAllVideoBrowser.ui.main.player

import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.addCallback
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.databinding.ViewDataBinding
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView.SHOW_BUFFERING_ALWAYS
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.data.repository.PlaybackStateRepository
import com.myAllVideoBrowser.databinding.FragmentPlayerBinding
import com.myAllVideoBrowser.databinding.FragmentPlayerButtonsBottomNoShadowBinding
import com.myAllVideoBrowser.ui.main.base.BaseFragment
import com.myAllVideoBrowser.util.AppLanguageHelper
import com.myAllVideoBrowser.util.AppUtil
import com.myAllVideoBrowser.util.FileUtil
import com.myAllVideoBrowser.util.SharedPrefHelper
import com.myAllVideoBrowser.util.get
import com.myAllVideoBrowser.util.proxy_utils.OkHttpProxyClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs

@UnstableApi
class VideoPlayerFragment : BaseFragment() {

    companion object {
        const val VIDEO_URL = "video_url"
        const val VIDEO_HEADERS = "video_headers"
        const val VIDEO_NAME = "video_name"

        private val SPEED_OPTIONS = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        private const val AUDIO_CHANNEL_ID = "SUPERX_AUDIO_PLAYBACK_CHANNEL"
        private const val AUDIO_NOTIFICATION_ID = 90421
        private const val ACTION_AUDIO_TOGGLE = "com.myAllVideoBrowser.action.AUDIO_TOGGLE"
        private const val ACTION_AUDIO_STOP = "com.myAllVideoBrowser.action.AUDIO_STOP"
        private const val DOUBLE_TAP_SEEK_MS = 10_000L
    }

    private enum class GestureMode {
        NONE, BRIGHTNESS, VOLUME, SEEK
    }

    @Inject
    lateinit var viewModelFactory: ViewModelProvider.Factory

    @Inject
    lateinit var appUtil: AppUtil

    @Inject
    lateinit var okHttpClient: OkHttpProxyClient

    @Inject
    lateinit var sharedPrefHelper: SharedPrefHelper

    @Inject
    lateinit var playbackStateRepository: PlaybackStateRepository

    private var player: ExoPlayer? = null

    private lateinit var videoPlayerViewModel: VideoPlayerViewModel

    private lateinit var dataBinding: PlayerBindingView
    private var rawBinding: ViewDataBinding? = null
    private var isStretched = false
    private var isScreenLocked = false
    private var isInPipMode = false
    private var isAudioOnlyMedia = false
    private var isBackgroundAudioEnabled = false
    private var currentSpeed = 1.0f
    private var hasAppliedInitialResume = false
    private var mediaResumeKey: String = ""
    private var isReceiverRegistered = false

    private var resumeSaverJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideHudRunnable = Runnable {
        if (::dataBinding.isInitialized) {
            dataBinding.gestureHud.visibility = View.GONE
        }
    }
    private val hideUnlockButtonRunnable = Runnable {
        if (::dataBinding.isInitialized && isScreenLocked) {
            dataBinding.btnUnlockScreen.visibility = View.GONE
        }
    }

    private val audioControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_AUDIO_TOGGLE -> {
                    val p = player ?: return
                    if (p.isPlaying) {
                        p.pause()
                    } else {
                        p.play()
                    }
                    updateBackgroundAudioNotification()
                }
                ACTION_AUDIO_STOP -> {
                    isBackgroundAudioEnabled = false
                    cancelBackgroundAudioNotification()
                    player?.pause()
                    handleClose()
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        videoPlayerViewModel =
            ViewModelProvider(this, viewModelFactory)[VideoPlayerViewModel::class.java]
        val binding: ViewDataBinding =
            if (sharedPrefHelper.getIsPlayerButtonsAtBottomNoShadow()) {
                FragmentPlayerButtonsBottomNoShadowBinding.inflate(inflater, container, false)
            } else {
                FragmentPlayerBinding.inflate(inflater, container, false)
            }
        rawBinding = binding
        dataBinding = PlayerBindingView.of(binding)

        arguments?.getString(VIDEO_HEADERS)?.let { rawHeaders ->
            try {
                val headers =
                    Json.parseToJsonElement(rawHeaders).jsonObject.mapValues { (_, value) ->
                        value.toString().removeSurrounding("\"")
                    }
                videoPlayerViewModel.setVideoHeaders(headers)
            } catch (_: Throwable) {
                videoPlayerViewModel.setVideoHeaders(emptyMap())
            }
        }
        arguments?.getString(VIDEO_NAME)?.let { videoPlayerViewModel.setVideoName(it) }

        val videoUrlStr = arguments?.getString(VIDEO_URL)
        if (videoUrlStr.isNullOrEmpty()) {
            Toast.makeText(context, R.string.invalid_video_url, Toast.LENGTH_SHORT).show()
            handleClose()
            return dataBinding.root
        }

        val iUrl = try {
            val parsedUri = videoUrlStr.toUri()
            if (parsedUri.scheme == null) {
                throw Exception("Invalid URI scheme")
            }
            parsedUri
        } catch (_: Throwable) {
            Toast.makeText(context, R.string.malformed_video_url, Toast.LENGTH_SHORT).show()
            handleClose()
            return dataBinding.root
        }
        videoPlayerViewModel.setVideoUrl(iUrl)
        mediaResumeKey = iUrl.toString()

        val videoName = videoPlayerViewModel.videoName.get() ?: ""
        isAudioOnlyMedia = FileUtil.isAudioFileName(videoName) || FileUtil.isAudioFileName(mediaResumeKey)
        isBackgroundAudioEnabled = isAudioOnlyMedia
        currentSpeed = sharedPrefHelper.getPlayerPlaybackSpeed()

        val url = videoPlayerViewModel.videoUrl.get() ?: Uri.EMPTY
        val headers = videoPlayerViewModel.videoHeaders.get() ?: emptyMap()

        val mediaFactory = createMediaFactory(headers, url.toString().startsWith("http"))
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(if (isAudioOnlyMedia) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        player = ExoPlayer.Builder(requireContext())
            .setRenderersFactory(createRenderFactory())
            .setMediaSourceFactory(mediaFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        val currentBinding: PlayerBindingView = dataBinding
        run {
            rawBinding?.let { viewBinding ->
                viewBinding.lifecycleOwner = viewLifecycleOwner
                when (viewBinding) {
                    is FragmentPlayerBinding -> viewBinding.setViewModel(videoPlayerViewModel)
                    is FragmentPlayerButtonsBottomNoShadowBinding -> viewBinding.setViewModel(
                        videoPlayerViewModel
                    )
                }
            }
            currentBinding.toolbar.setNavigationOnClickListener(navigationIconClickListener)
            setupToolbarMenu()
            setupLockControls()
            setupGestureControls()

            currentBinding.videoView.player = player
            currentBinding.videoView.setShowBuffering(SHOW_BUFFERING_ALWAYS)
            currentBinding.videoView.setFullscreenButtonClickListener {
                toggleStretchMode()
            }

            player?.setPlaybackSpeed(currentSpeed)
            player?.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_READY -> {
                            currentBinding.loadingBar.visibility = View.GONE
                            applySavedResumePositionOnce()
                        }
                        Player.STATE_ENDED -> {
                            currentBinding.loadingBar.visibility = View.GONE
                            playbackStateRepository.removeResumePosition(mediaResumeKey)
                            cancelBackgroundAudioNotification()
                        }
                        Player.STATE_IDLE -> {
                            currentBinding.loadingBar.visibility = View.GONE
                        }
                        else -> {
                            currentBinding.loadingBar.visibility = View.VISIBLE
                        }
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isBackgroundAudioEnabled) {
                        updateBackgroundAudioNotification()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    val ctx = context
                    if (!isAdded || ctx == null) {
                        return
                    }
                    if (videoPlayerViewModel.videoUrl.get().toString().startsWith("http")) {
                        MaterialAlertDialogBuilder(ctx)
                            .setTitle(R.string.download_only_title)
                            .setMessage(R.string.download_only_message)
                            .setPositiveButton(R.string.ok) { dialog, _ ->
                                dialog.dismiss()
                                handleClose()
                            }
                            .show()
                    }
                    val detail = error.message ?: getString(R.string.download_error)
                    Toast.makeText(
                        ctx,
                        getString(R.string.error_loading_video, detail),
                        Toast.LENGTH_LONG
                    ).show()
                }
            })

            if (url != Uri.EMPTY) {
                try {
                    val mediaItem: MediaItem = MediaItem.fromUri(url)
                    player?.setMediaItem(mediaItem)
                    player?.prepare()
                    player?.playWhenReady = true
                } catch (e: Throwable) {
                    context?.let { ctx ->
                        Toast.makeText(
                            ctx,
                            ctx.getString(R.string.error_loading_video, e.message ?: ""),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    handleClose()
                }
            }
        }

        return dataBinding.root
    }

    private fun applySavedResumePositionOnce() {
        if (hasAppliedInitialResume) return
        hasAppliedInitialResume = true
        val p = player ?: return
        val savedMs = playbackStateRepository.getResumePosition(mediaResumeKey)
        val duration = p.duration
        if (savedMs > 3_000L && (duration <= 0L || savedMs < duration - 3_000L)) {
            p.seekTo(savedMs)
            context?.let { ctx ->
                val formatted = PlaybackStateRepository.formatTimeMs(savedMs)
                Toast.makeText(
                    ctx,
                    ctx.getString(R.string.player_resumed_from, formatted),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun saveCurrentPlaybackProgress() {
        val p = player ?: return
        if (mediaResumeKey.isBlank()) return
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = if (p.duration > 0L) p.duration else 0L
        playbackStateRepository.saveResumePosition(mediaResumeKey, pos, dur)
        playbackStateRepository.updatePlaybackState(
            videoUrl = videoPlayerViewModel.videoUrl.get(),
            position = pos,
            isPlaying = p.isPlaying,
            title = videoPlayerViewModel.videoName.get()
        )
    }

    private fun setupToolbarMenu() {
        val menu = dataBinding.toolbar.menu
        updateSpeedMenuLabel()
        updateBackgroundAudioUi()
        menu.findItem(R.id.action_pip)?.isVisible =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isAudioOnlyMedia

        dataBinding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_playback_speed -> {
                    showSpeedSelectorDialog()
                    true
                }
                R.id.action_background_audio -> {
                    toggleBackgroundAudio()
                    true
                }
                R.id.action_pip -> {
                    val (w, h) = getCurrentVideoDimensions()
                    val entered = (activity as? VideoPlayerActivity)?.enterPipMode(w, h) == true
                    if (!entered) {
                        context?.let {
                            Toast.makeText(it, R.string.player_pip_unavailable, Toast.LENGTH_SHORT).show()
                        }
                    }
                    true
                }
                R.id.action_screen_lock -> {
                    setScreenLocked(true)
                    true
                }
                else -> false
            }
        }
    }

    private fun formatSpeed(speed: Float): String {
        return if (speed == speed.toInt().toFloat()) {
            String.format(Locale.US, "%.1fx", speed)
        } else {
            String.format(Locale.US, "%sx", speed.toString().trimEnd('0').trimEnd('.'))
        }
    }

    private fun updateSpeedMenuLabel() {
        dataBinding.toolbar.menu.findItem(R.id.action_playback_speed)?.title =
            formatSpeed(currentSpeed)
    }

    private fun showSpeedSelectorDialog() {
        val ctx = context ?: return
        val labels = SPEED_OPTIONS.map { formatSpeed(it) }.toTypedArray()
        val currentIdx = SPEED_OPTIONS.indexOfFirst { abs(it - currentSpeed) < 0.01f }
            .takeIf { it >= 0 } ?: 2
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.player_speed_title)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                currentSpeed = SPEED_OPTIONS[which]
                sharedPrefHelper.setPlayerPlaybackSpeed(currentSpeed)
                player?.setPlaybackSpeed(currentSpeed)
                updateSpeedMenuLabel()
                showGestureHud(R.drawable.ic_speed_24px, formatSpeed(currentSpeed))
                dialog.dismiss()
            }
            .setNegativeButton(R.string.all_text_cancel, null)
            .show()
    }

    private fun toggleBackgroundAudio() {
        isBackgroundAudioEnabled = !isBackgroundAudioEnabled
        updateBackgroundAudioUi()
        context?.let { ctx ->
            val msg = if (isBackgroundAudioEnabled) {
                R.string.player_bg_audio_enabled_toast
            } else {
                cancelBackgroundAudioNotification()
                R.string.player_bg_audio_disabled_toast
            }
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateBackgroundAudioUi() {
        dataBinding.bgAudioBadge.visibility =
            if (isBackgroundAudioEnabled && !isInPipMode && !isScreenLocked) View.VISIBLE else View.GONE
        dataBinding.toolbar.menu.findItem(R.id.action_background_audio)?.title =
            getString(
                if (isBackgroundAudioEnabled) R.string.player_background_audio_on
                else R.string.player_background_audio
            )
    }

    private fun setupLockControls() {
        dataBinding.lockOverlay.setOnClickListener {
            if (isScreenLocked) {
                dataBinding.btnUnlockScreen.visibility = View.VISIBLE
                mainHandler.removeCallbacks(hideUnlockButtonRunnable)
                mainHandler.postDelayed(hideUnlockButtonRunnable, 3000L)
            }
        }
        dataBinding.btnUnlockScreen.setOnClickListener {
            setScreenLocked(false)
        }
    }

    private fun setScreenLocked(locked: Boolean) {
        isScreenLocked = locked
        if (locked) {
            dataBinding.toolbar.visibility = View.GONE
            dataBinding.bgAudioBadge.visibility = View.GONE
            dataBinding.videoView.hideController()
            dataBinding.videoView.useController = false
            dataBinding.lockOverlay.visibility = View.VISIBLE
            dataBinding.btnUnlockScreen.visibility = View.VISIBLE
            mainHandler.removeCallbacks(hideUnlockButtonRunnable)
            mainHandler.postDelayed(hideUnlockButtonRunnable, 2500L)
            context?.let {
                Toast.makeText(it, R.string.player_screen_locked_toast, Toast.LENGTH_SHORT).show()
            }
        } else {
            mainHandler.removeCallbacks(hideUnlockButtonRunnable)
            dataBinding.lockOverlay.visibility = View.GONE
            dataBinding.videoView.useController = !isInPipMode
            if (!isInPipMode && !isStretched) {
                dataBinding.toolbar.visibility = View.VISIBLE
            }
            updateBackgroundAudioUi()
            dataBinding.videoView.showController()
            context?.let {
                Toast.makeText(it, R.string.player_screen_unlocked_toast, Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestureControls() {
        val ctx = requireContext()
        val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        val audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        var gestureMode = GestureMode.NONE
        var downX = 0f
        var downY = 0f
        var initialBrightness = 0.5f
        var initialVolume = 0
        var maxVolume = 15
        var initialSeekPos = 0L
        var targetSeekPos = 0L
        var ignoreEdgeGesture = false

        val gestureDetector = GestureDetector(
            ctx,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (isScreenLocked || isInPipMode) return false
                    val p = player ?: return false
                    val width = dataBinding.videoView.width.coerceAtLeast(1)
                    val x = e.x
                    when {
                        x < width * 0.35f -> {
                            val nextPos = (p.currentPosition - DOUBLE_TAP_SEEK_MS).coerceAtLeast(0L)
                            p.seekTo(nextPos)
                            showGestureHud(
                                R.drawable.ic_replay_24px,
                                "-10s\n${PlaybackStateRepository.formatTimeMs(nextPos)}"
                            )
                        }
                        x > width * 0.65f -> {
                            val dur = p.duration
                            val nextPos = if (dur > 0L) {
                                (p.currentPosition + DOUBLE_TAP_SEEK_MS).coerceAtMost(dur)
                            } else {
                                p.currentPosition + DOUBLE_TAP_SEEK_MS
                            }
                            p.seekTo(nextPos)
                            showGestureHud(
                                R.drawable.play_circle_24px,
                                "+10s\n${PlaybackStateRepository.formatTimeMs(nextPos)}"
                            )
                        }
                        else -> {
                            if (p.isPlaying) {
                                p.pause()
                                showGestureHud(
                                    R.drawable.pause_circle_24px,
                                    getString(R.string.player_paused_indicator)
                                )
                            } else {
                                p.play()
                                showGestureHud(
                                    R.drawable.play_circle_24px,
                                    getString(R.string.player_playing_indicator)
                                )
                            }
                        }
                    }
                    return true
                }
            }
        )

        dataBinding.videoView.setOnTouchListener { v, event ->
            if (isScreenLocked || isInPipMode) {
                return@setOnTouchListener false
            }

            if (gestureDetector.onTouchEvent(event)) {
                return@setOnTouchListener true
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    gestureMode = GestureMode.NONE
                    val h = v.height.coerceAtLeast(1)
                    ignoreEdgeGesture = downY < h * 0.12f || downY > h * 0.88f

                    val win = getActivity(context)?.window
                    val currentScreenBrightness = win?.attributes?.screenBrightness ?: -1f
                    initialBrightness = if (currentScreenBrightness in 0.01f..1.0f) {
                        currentScreenBrightness
                    } else {
                        0.5f
                    }
                    maxVolume = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                    initialVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                    initialSeekPos = player?.currentPosition ?: 0L
                    targetSeekPos = initialSeekPos
                    false
                }

                MotionEvent.ACTION_MOVE -> {
                    if (ignoreEdgeGesture) return@setOnTouchListener false
                    val dx = event.x - downX
                    val dy = event.y - downY

                    if (gestureMode == GestureMode.NONE) {
                        if (abs(dx) > touchSlop * 1.5f && abs(dx) > abs(dy) * 1.3f) {
                            gestureMode = GestureMode.SEEK
                        } else if (abs(dy) > touchSlop * 1.5f && abs(dy) > abs(dx) * 1.3f) {
                            gestureMode = if (downX < v.width * 0.5f) {
                                GestureMode.BRIGHTNESS
                            } else {
                                GestureMode.VOLUME
                            }
                        } else {
                            return@setOnTouchListener false
                        }
                    }

                    val width = v.width.coerceAtLeast(1).toFloat()
                    val height = v.height.coerceAtLeast(1).toFloat()

                    when (gestureMode) {
                        GestureMode.BRIGHTNESS -> {
                            val delta = (-dy / (height * 0.65f))
                            val nextBrightness = (initialBrightness + delta).coerceIn(0.01f, 1.0f)
                            getActivity(context)?.window?.let { win ->
                                val lp = win.attributes
                                lp.screenBrightness = nextBrightness
                                win.attributes = lp
                            }
                            val pct = (nextBrightness * 100f).toInt().coerceIn(1, 100)
                            showGestureHud(
                                R.drawable.ic_brightness_24px,
                                getString(R.string.player_brightness_format, pct),
                                autoHide = false
                            )
                            true
                        }
                        GestureMode.VOLUME -> {
                            val deltaRatio = (-dy / (height * 0.65f))
                            val targetVol = (initialVolume + (deltaRatio * maxVolume).toInt())
                                .coerceIn(0, maxVolume)
                            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                            val pct = ((targetVol * 100f) / maxVolume).toInt().coerceIn(0, 100)
                            showGestureHud(
                                R.drawable.ic_volume_up_24px,
                                getString(R.string.player_volume_format, pct),
                                autoHide = false
                            )
                            true
                        }
                        GestureMode.SEEK -> {
                            val p = player ?: return@setOnTouchListener true
                            val duration = p.duration
                            val seekDeltaMs = ((dx / width) * 90_000L).toLong()
                            targetSeekPos = if (duration > 0L) {
                                (initialSeekPos + seekDeltaMs).coerceIn(0L, duration)
                            } else {
                                (initialSeekPos + seekDeltaMs).coerceAtLeast(0L)
                            }
                            val sign = if (seekDeltaMs >= 0L) "+" else "-"
                            val deltaSec = abs(seekDeltaMs) / 1000L
                            val targetStr = PlaybackStateRepository.formatTimeMs(targetSeekPos)
                            val durStr = if (duration > 0L) {
                                " / ${PlaybackStateRepository.formatTimeMs(duration)}"
                            } else {
                                ""
                            }
                            showGestureHud(
                                R.drawable.play_circle_24px,
                                "$sign${deltaSec}s\n$targetStr$durStr",
                                autoHide = false
                            )
                            true
                        }
                        GestureMode.NONE -> false
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (gestureMode != GestureMode.NONE) {
                        if (gestureMode == GestureMode.SEEK && event.actionMasked == MotionEvent.ACTION_UP) {
                            player?.seekTo(targetSeekPos)
                        }
                        gestureMode = GestureMode.NONE
                        scheduleHideHud()
                        true
                    } else {
                        false
                    }
                }

                else -> false
            }
        }
    }

    private fun showGestureHud(iconRes: Int, text: String, autoHide: Boolean = true) {
        if (!::dataBinding.isInitialized) return
        dataBinding.gestureIcon.setImageResource(iconRes)
        dataBinding.gestureText.text = text
        dataBinding.gestureHud.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideHudRunnable)
        if (autoHide) {
            scheduleHideHud()
        }
    }

    private fun scheduleHideHud() {
        mainHandler.removeCallbacks(hideHudRunnable)
        mainHandler.postDelayed(hideHudRunnable, 900L)
    }

    fun shouldAutoEnterPip(): Boolean {
        val p = player ?: return false
        return !isAudioOnlyMedia && !isBackgroundAudioEnabled && !isScreenLocked && p.isPlaying
    }

    fun getCurrentVideoDimensions(): Pair<Int, Int> {
        val size = player?.videoSize
        val w = size?.width ?: 16
        val h = size?.height ?: 9
        return if (w > 0 && h > 0) Pair(w, h) else Pair(16, 9)
    }

    fun onPipModeChanged(inPip: Boolean) {
        isInPipMode = inPip
        if (!::dataBinding.isInitialized) return
        if (inPip) {
            dataBinding.toolbar.visibility = View.GONE
            dataBinding.bgAudioBadge.visibility = View.GONE
            dataBinding.gestureHud.visibility = View.GONE
            dataBinding.lockOverlay.visibility = View.GONE
            dataBinding.videoView.hideController()
            dataBinding.videoView.useController = false
        } else {
            if (isScreenLocked) {
                dataBinding.lockOverlay.visibility = View.VISIBLE
                dataBinding.videoView.useController = false
            } else {
                dataBinding.videoView.useController = true
                if (!isStretched) {
                    dataBinding.toolbar.visibility = View.VISIBLE
                }
                updateBackgroundAudioUi()
            }
        }
    }

    private fun registerAudioControlReceiver() {
        if (isReceiverRegistered) return
        val ctx = context ?: return
        val filter = IntentFilter().apply {
            addAction(ACTION_AUDIO_TOGGLE)
            addAction(ACTION_AUDIO_STOP)
        }
        ContextCompat.registerReceiver(
            ctx,
            audioControlReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isReceiverRegistered = true
    }

    private fun unregisterAudioControlReceiver() {
        if (!isReceiverRegistered) return
        try {
            context?.unregisterReceiver(audioControlReceiver)
        } catch (_: Throwable) {
        }
        isReceiverRegistered = false
    }

    private fun updateBackgroundAudioNotification() {
        val ctx = context ?: return
        val p = player ?: return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val l10n = AppLanguageHelper.localizedContext(ctx)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                AUDIO_CHANNEL_ID,
                l10n.getString(R.string.player_background_audio),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setSound(null, null)
            }
            nm.createNotificationChannel(channel)
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val openIntent = Intent(ctx, VideoPlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        val openPending = PendingIntent.getActivity(ctx, 101, openIntent, flags)

        val toggleIntent = Intent(ACTION_AUDIO_TOGGLE).setPackage(ctx.packageName)
        val togglePending = PendingIntent.getBroadcast(ctx, 102, toggleIntent, flags)

        val stopIntent = Intent(ACTION_AUDIO_STOP).setPackage(ctx.packageName)
        val stopPending = PendingIntent.getBroadcast(ctx, 103, stopIntent, flags)

        val title = videoPlayerViewModel.videoName.get()?.ifBlank {
            l10n.getString(R.string.app_name)
        } ?: l10n.getString(R.string.app_name)

        val toggleLabel = l10n.getString(
            if (p.isPlaying) R.string.progress_menu_pause else R.string.progress_menu_resume
        )
        val toggleIcon = if (p.isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }

        val notification = NotificationCompat.Builder(ctx, AUDIO_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note_24px)
            .setContentTitle(title)
            .setContentText(l10n.getString(R.string.player_bg_audio_active))
            .setContentIntent(openPending)
            .setOngoing(p.isPlaying)
            .setOnlyAlertOnce(true)
            .addAction(toggleIcon, toggleLabel, togglePending)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                l10n.getString(R.string.player_bg_audio_stop),
                stopPending
            )
            .build()

        try {
            nm.notify(AUDIO_NOTIFICATION_ID, notification)
        } catch (_: Throwable) {
        }
    }

    private fun cancelBackgroundAudioNotification() {
        val ctx = context ?: return
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(AUDIO_NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        registerAudioControlReceiver()
        handleBackPressed()
        handlePlayerEvents()
        videoPlayerViewModel.start()
        getActivity(context)?.let { appUtil.hideSystemUI(it.window, dataBinding.root) }

        resumeSaverJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                delay(3_000L)
                if (player?.isPlaying == true) {
                    saveCurrentPlaybackProgress()
                }
            }
        }
    }

    private fun getActivity(context: Context?): Activity? {
        if (context == null) {
            return null
        } else if (context is ContextWrapper) {
            return if (context is Activity) {
                context
            } else {
                getActivity(context.baseContext)
            }
        }
        return null
    }

    override fun onResume() {
        super.onResume()
        if (!isBackgroundAudioEnabled) {
            cancelBackgroundAudioNotification()
        }
    }

    override fun onPause() {
        saveCurrentPlaybackProgress()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        saveCurrentPlaybackProgress()
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            activity?.isInPictureInPictureMode == true
        val isFinishing = activity?.isFinishing == true
        if (!isFinishing && (inPip || (isBackgroundAudioEnabled && player?.isPlaying == true))) {
            if (isBackgroundAudioEnabled && !inPip) {
                updateBackgroundAudioNotification()
            }
            return
        }
        player?.playWhenReady = false
        player?.pause()
    }

    override fun onDestroyView() {
        saveCurrentPlaybackProgress()
        resumeSaverJob?.cancel()
        resumeSaverJob = null
        mainHandler.removeCallbacksAndMessages(null)
        unregisterAudioControlReceiver()
        cancelBackgroundAudioNotification()
        getActivity(context)?.let { appUtil.showSystemUI(it.window, dataBinding.root) }
        videoPlayerViewModel.stop()
        dataBinding.videoView.player = null
        player?.release()
        player = null
        super.onDestroyView()
    }

    private val navigationIconClickListener = View.OnClickListener {
        handleClose()
    }

    private fun handlePlayerEvents() {
        videoPlayerViewModel.stopPlayerEvent.observe(viewLifecycleOwner) {
            player?.stop()
        }
    }

    private fun createRenderFactory(): RenderersFactory {
        return DefaultRenderersFactory(requireContext().applicationContext)
            .setExtensionRendererMode(EXTENSION_RENDERER_MODE_PREFER)
            .setMediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                var decoderInfos =
                    MediaCodecSelector.DEFAULT
                        .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
                if (MimeTypes.VIDEO_H264 == mimeType) {
                    decoderInfos = ArrayList(decoderInfos)
                    decoderInfos.reverse()
                }
                decoderInfos
            }
    }

    private fun createMediaFactory(
        headers: Map<String, String>,
        isHttp: Boolean
    ): DefaultMediaSourceFactory {
        val dataSourceFactory: DataSource.Factory = if (isHttp) {
            OkHttpDataSource.Factory(okHttpClient.getProxyOkHttpClient())
                .setDefaultRequestProperties(headers)
        } else {
            DefaultDataSource.Factory(requireContext())
        }

        return DefaultMediaSourceFactory(requireContext()).setDataSourceFactory(dataSourceFactory)
    }

    private fun handleBackPressed() {
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            if (isScreenLocked) {
                dataBinding.btnUnlockScreen.visibility = View.VISIBLE
                mainHandler.removeCallbacks(hideUnlockButtonRunnable)
                mainHandler.postDelayed(hideUnlockButtonRunnable, 2500L)
                context?.let {
                    Toast.makeText(it, R.string.player_screen_locked_toast, Toast.LENGTH_SHORT).show()
                }
            } else {
                handleClose()
            }
        }
    }

    private fun handleClose() {
        saveCurrentPlaybackProgress()
        cancelBackgroundAudioNotification()
        videoPlayerViewModel.stop()
        activity?.finish()
    }

    private fun toggleStretchMode() {
        isStretched = !isStretched

        if (isStretched) {
            dataBinding.videoView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            dataBinding.toolbar.visibility = View.GONE
        } else {
            dataBinding.videoView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            if (!isInPipMode && !isScreenLocked) {
                dataBinding.toolbar.visibility = View.VISIBLE
            }
        }
    }
}

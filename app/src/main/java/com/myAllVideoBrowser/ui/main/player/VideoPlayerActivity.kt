package com.myAllVideoBrowser.ui.main.player

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.Window
import android.view.WindowManager
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.ui.main.base.BaseActivity
import com.myAllVideoBrowser.util.ext.addFragment

class VideoPlayerActivity : BaseActivity() {

    override fun preferDarkSystemBars(): Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportRequestWindowFeature(Window.FEATURE_NO_TITLE)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)

        if (savedInstanceState == null) {
            intent.extras?.let { addFragment(R.id.player_content_frame, it, ::VideoPlayerFragment) }
        }
    }

    @OptIn(UnstableApi::class)
    private fun currentPlayerFragment(): VideoPlayerFragment? {
        return supportFragmentManager.findFragmentById(R.id.player_content_frame) as? VideoPlayerFragment
    }

    @OptIn(UnstableApi::class)
    fun enterPipMode(width: Int = 16, height: Int = 9): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return try {
            val safeRatio = clampAspectRatio(width, height)
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(safeRatio)
                .build()
            enterPictureInPictureMode(params)
        } catch (_: Throwable) {
            false
        }
    }

    private fun clampAspectRatio(width: Int, height: Int): Rational {
        if (width <= 0 || height <= 0) return Rational(16, 9)
        val ratio = width.toFloat() / height.toFloat()
        return when {
            ratio < 0.42f -> Rational(42, 100)
            ratio > 2.38f -> Rational(238, 100)
            else -> Rational(width, height)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val fragment = currentPlayerFragment()
            if (fragment != null && fragment.shouldAutoEnterPip()) {
                val (w, h) = fragment.getCurrentVideoDimensions()
                enterPipMode(w, h)
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        currentPlayerFragment()?.onPipModeChanged(isInPictureInPictureMode)
    }
}

package com.myAllVideoBrowser.ui.main.player

import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.databinding.ViewDataBinding
import androidx.media3.ui.PlayerView
import com.google.android.material.appbar.MaterialToolbar

/**
 * Common view holder for the two generated player data bindings:
 * - FragmentPlayerBinding (default controls)
 * - FragmentPlayerButtonsBottomNoShadowBinding (controls without shadow)
 */
interface PlayerBindingView {
    val root: View
    val loadingBar: ProgressBar
    val toolbar: MaterialToolbar
    val videoView: PlayerView
    val gestureHud: View
    val gestureIcon: ImageView
    val gestureText: TextView
    val lockOverlay: View
    val btnUnlockScreen: View
    val bgAudioBadge: TextView

    companion object {
        fun of(binding: ViewDataBinding): PlayerBindingView = when (binding) {
            is com.myAllVideoBrowser.databinding.FragmentPlayerBinding -> wrapper(
                binding.root,
                binding.loadingBar,
                binding.toolbar,
                binding.videoView,
                binding.gestureHud,
                binding.ivGestureIcon,
                binding.tvGestureText,
                binding.lockOverlay,
                binding.btnUnlockScreen,
                binding.tvBgAudioBadge
            )

            is com.myAllVideoBrowser.databinding.FragmentPlayerButtonsBottomNoShadowBinding -> wrapper(
                binding.root,
                binding.loadingBar,
                binding.toolbar,
                binding.videoView,
                binding.gestureHud,
                binding.ivGestureIcon,
                binding.tvGestureText,
                binding.lockOverlay,
                binding.btnUnlockScreen,
                binding.tvBgAudioBadge
            )

            else -> throw IllegalArgumentException("Unsupported player binding: ${binding.javaClass}")
        }

        private fun wrapper(
            root: View,
            loadingBar: ProgressBar,
            toolbar: MaterialToolbar,
            videoView: PlayerView,
            gestureHud: View,
            gestureIcon: ImageView,
            gestureText: TextView,
            lockOverlay: View,
            btnUnlockScreen: View,
            bgAudioBadge: TextView
        ): PlayerBindingView = object : PlayerBindingView {
            override val root: View get() = root
            override val loadingBar: ProgressBar get() = loadingBar
            override val toolbar: MaterialToolbar get() = toolbar
            override val videoView: PlayerView get() = videoView
            override val gestureHud: View get() = gestureHud
            override val gestureIcon: ImageView get() = gestureIcon
            override val gestureText: TextView get() = gestureText
            override val lockOverlay: View get() = lockOverlay
            override val btnUnlockScreen: View get() = btnUnlockScreen
            override val bgAudioBadge: TextView get() = bgAudioBadge
        }
    }
}

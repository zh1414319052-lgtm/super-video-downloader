package com.myAllVideoBrowser.util

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.interpolator.view.animation.FastOutSlowInInterpolator

/**
 * Lightweight, interruptible, reduced-motion-safe animation helpers
 * implementing design/style_e/MOTION_SPEC.md.
 */
object StyleEMotion {

    private val fastOutSlowIn = FastOutSlowInInterpolator()
    private val decelerate = DecelerateInterpolator(1.8f)
    private val accelerate = AccelerateInterpolator(1.5f)

    fun isReducedMotion(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Throwable) {
            false
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachFrostPressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            if (!v.isEnabled || isReducedMotion(v.context)) {
                return@setOnTouchListener false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(0.97f)
                        .scaleY(0.97f)
                        .alpha(0.92f)
                        .setDuration(110L)
                        .setInterpolator(fastOutSlowIn)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(160L)
                        .setInterpolator(fastOutSlowIn)
                        .start()
                }
            }
            false
        }
    }

    fun showBannerAnimated(view: View) {
        val wasVisible = view.visibility == View.VISIBLE && view.alpha >= 0.99f
        if (wasVisible) return
        view.animate().cancel()
        if (isReducedMotion(view.context)) {
            view.alpha = 1f
            view.translationY = 0f
            view.visibility = View.VISIBLE
            return
        }
        val offsetPx = -10f * view.resources.displayMetrics.density
        view.alpha = 0f
        view.translationY = offsetPx
        view.visibility = View.VISIBLE
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(decelerate)
            .start()
    }

    fun hideBannerAnimated(view: View) {
        if (view.visibility != View.VISIBLE) return
        view.animate().cancel()
        if (isReducedMotion(view.context)) {
            view.visibility = View.GONE
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        val offsetPx = -8f * view.resources.displayMetrics.density
        view.animate()
            .alpha(0f)
            .translationY(offsetPx)
            .setDuration(160L)
            .setInterpolator(accelerate)
            .withEndAction {
                view.visibility = View.GONE
                view.alpha = 1f
                view.translationY = 0f
            }
            .start()
    }

    fun animateIndicatorTo(indicator: View, targetX: Float, animate: Boolean) {
        indicator.animate().cancel()
        if (!animate || isReducedMotion(indicator.context)) {
            indicator.translationX = targetX
            return
        }
        indicator.animate()
            .translationX(targetX)
            .setDuration(240L)
            .setInterpolator(fastOutSlowIn)
            .start()
    }
}

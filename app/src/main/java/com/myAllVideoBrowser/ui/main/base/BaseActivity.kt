package com.myAllVideoBrowser.ui.main.base

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowInsetsControllerCompat
import com.myAllVideoBrowser.util.AppLanguageHelper
import dagger.android.support.DaggerAppCompatActivity

abstract class BaseActivity : DaggerAppCompatActivity() {

    protected open fun preferDarkSystemBars(): Boolean = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageHelper.wrapContext(newBase))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguageHelper.applyToContextResources(this)
        applyStyleESystemBarPolarity()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguageHelper.applyToContextResources(this)
        val isNight = isCurrentlyNightMode() || preferDarkSystemBars()
        val barStyle = if (isNight) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle
        )
        // Intentionally do NOT call DynamicColors.applyToActivityIfAvailable(this)
        // so Android 12+ wallpaper colors never override Style E Liquid Frost Violet Glass.
        super.onCreate(savedInstanceState)
        applyStyleESystemBarPolarity()
    }

    protected fun isCurrentlyNightMode(): Boolean {
        val uiMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    protected fun applyStyleESystemBarPolarity() {
        val useLightIcons = isCurrentlyNightMode() || preferDarkSystemBars()
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !useLightIcons
        controller.isAppearanceLightNavigationBars = !useLightIcons
    }
}

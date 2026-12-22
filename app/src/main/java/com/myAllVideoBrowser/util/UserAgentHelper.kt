package com.myAllVideoBrowser.util

import com.myAllVideoBrowser.ui.main.home.browser.BrowserFragment

enum class UserAgentPreset(val key: String) {
    DEFAULT("DEFAULT"),
    ANDROID_CHROME("ANDROID_CHROME"),
    IOS_SAFARI("IOS_SAFARI"),
    DESKTOP_CHROME("DESKTOP_CHROME"),
    CUSTOM("CUSTOM");

    companion object {
        fun fromKey(key: String?): UserAgentPreset {
            return entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
        }
    }
}

object UserAgentHelper {
    const val ANDROID_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    const val IOS_SAFARI_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"
    const val DESKTOP_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /**
     * Resolves the User-Agent string to assign to WebView.settings.userAgentString.
     * Returning null resets WebView to the platform default User-Agent.
     */
    fun resolveWebViewUserAgent(
        preset: UserAgentPreset,
        customUserAgent: String,
        isDesktopMode: Boolean
    ): String? {
        if (isDesktopMode) {
            return DESKTOP_CHROME_UA
        }
        return when (preset) {
            UserAgentPreset.DEFAULT -> null
            UserAgentPreset.ANDROID_CHROME -> ANDROID_CHROME_UA
            UserAgentPreset.IOS_SAFARI -> IOS_SAFARI_UA
            UserAgentPreset.DESKTOP_CHROME -> DESKTOP_CHROME_UA
            UserAgentPreset.CUSTOM -> customUserAgent.trim().ifEmpty { null }
        }
    }

    fun resolveWebViewUserAgent(
        sharedPrefHelper: SharedPrefHelper,
        isDesktopMode: Boolean
    ): String? {
        val preset = UserAgentPreset.fromKey(sharedPrefHelper.getUserAgentPreset())
        return resolveWebViewUserAgent(
            preset = preset,
            customUserAgent = sharedPrefHelper.getCustomUserAgent(),
            isDesktopMode = isDesktopMode
        )
    }

    fun resolveEffectiveUserAgent(
        sharedPrefHelper: SharedPrefHelper,
        isDesktopMode: Boolean
    ): String {
        return resolveWebViewUserAgent(sharedPrefHelper, isDesktopMode)
            ?: BrowserFragment.MOBILE_USER_AGENT
    }
}

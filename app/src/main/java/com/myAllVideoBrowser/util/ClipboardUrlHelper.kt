package com.myAllVideoBrowser.util

import java.util.Locale

object ClipboardUrlHelper {

    private val URL_REGEX = Regex("""https?://[^\s<>"'\u3000\uFF0C\u3002\uFF01\uFF1F\u3001]+""", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCTUATION = setOf('.', ',', ';', ':', ')', ']', '}', '>', '!', '?', '"', '\'', '】', '）', '》', '」', '』', '”', '’')

    private val DIRECT_MEDIA_EXTENSIONS = setOf(
        ".mp4", ".m4v", ".webm", ".mkv", ".mov", ".m3u8", ".mpd",
        ".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".flac"
    )

    @Volatile
    private var lastDismissedUrl: String? = null

    fun extractFirstHttpUrl(rawText: CharSequence?): String? {
        if (rawText.isNullOrBlank()) return null
        val match = URL_REGEX.find(rawText) ?: return null
        var candidate = match.value.trim()
        while (candidate.isNotEmpty() && candidate.last() in TRAILING_PUNCTUATION) {
            candidate = candidate.dropLast(1)
        }
        return if (candidate.length > "https://".length &&
            (candidate.startsWith("http://", ignoreCase = true) ||
                candidate.startsWith("https://", ignoreCase = true))
        ) {
            candidate
        } else {
            null
        }
    }

    fun isDirectMediaUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return DIRECT_MEDIA_EXTENSIONS.any { cleanPath.endsWith(it) }
    }

    fun shouldOfferBannerFor(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url != lastDismissedUrl
    }

    fun markDismissed(url: String?) {
        if (!url.isNullOrBlank()) {
            lastDismissedUrl = url
        }
    }
}

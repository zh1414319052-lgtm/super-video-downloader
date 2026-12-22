package com.myAllVideoBrowser.util

import android.content.Context
import com.myAllVideoBrowser.R
import java.text.SimpleDateFormat
import java.util.Date

object DateUtils {
    fun formatDateTime(timestamp: Long, context: Context? = null): String {
        val targetLocale = AppLanguageHelper.resolveSystemTargetLocale()
        if (timestamp == 0L) {
            val ctx = context ?: ContextUtils.getApplicationContext()
            return if (ctx != null) {
                AppLanguageHelper.localizedContext(ctx).getString(R.string.never)
            } else {
                if (targetLocale.language == "zh") "从未" else "Never"
            }
        }
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", targetLocale)
        return sdf.format(Date(timestamp))
    }
}

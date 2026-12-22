package com.myAllVideoBrowser.data.local.model

import android.net.Uri

data class LocalVideo(
    var id: Long,
    var uri: Uri,
    var name: String,
    var isPrivate: Boolean = false,
    var size: String = "",
    var sizeBytes: Long = 0L,
    var lastModified: Long = 0L,
    var isAudio: Boolean = false,
    var resumeProgressText: String = ""
) {

    val thumbnailPath: Uri
        get() = uri

}

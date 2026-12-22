package com.myAllVideoBrowser.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardUrlHelperTest {

    @Test
    fun extractsUrlFromSharedChineseTextAndTrimsTrailingPunctuation() {
        val raw = "快来看看这个精彩视频 https://example.com/watch?v=12345）。太棒了"
        assertEquals("https://example.com/watch?v=12345", ClipboardUrlHelper.extractFirstHttpUrl(raw))
    }

    @Test
    fun returnsNullWhenNoHttpUrlPresent() {
        assertNull(ClipboardUrlHelper.extractFirstHttpUrl("plain text without link"))
        assertNull(ClipboardUrlHelper.extractFirstHttpUrl(""))
        assertNull(ClipboardUrlHelper.extractFirstHttpUrl(null))
    }

    @Test
    fun detectsDirectMediaUrls() {
        assertTrue(ClipboardUrlHelper.isDirectMediaUrl("https://cdn.example.com/video/stream.m3u8?token=abc"))
        assertTrue(ClipboardUrlHelper.isDirectMediaUrl("https://cdn.example.com/clip.MP4"))
        assertFalse(ClipboardUrlHelper.isDirectMediaUrl("https://example.com/watch?v=123"))
    }
}

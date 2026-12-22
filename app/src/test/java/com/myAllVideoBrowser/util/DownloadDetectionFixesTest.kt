package com.myAllVideoBrowser.util

import com.myAllVideoBrowser.data.local.room.entity.VideoFormatEntity
import com.myAllVideoBrowser.ui.main.home.browser.ContentType
import com.myAllVideoBrowser.ui.main.home.browser.detectedVideos.VideoDetectionTabViewModel
import com.myAllVideoBrowser.util.downloaders.youtubedl_downloader.YoutubeDlDownloaderWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadDetectionFixesTest {

    @Test
    fun formatSelector_genericNullVcodec_doesNotForceBestAudio() {
        val fmt = VideoFormatEntity(
            formatId = "mp4",
            vcodec = "null",
            acodec = "none"
        )
        assertEquals("mp4/best", YoutubeDlDownloaderWorker.buildFormatSelector(fmt))
        assertFalse(YoutubeDlDownloaderWorker.isAudioOnlyFormat(fmt, false))
    }

    @Test
    fun formatSelector_unknownVcodec_usesSafeFallback() {
        val fmt = VideoFormatEntity(
            formatId = "0",
            vcodec = "unknown",
            acodec = "none"
        )
        assertEquals("0/best", YoutubeDlDownloaderWorker.buildFormatSelector(fmt))
    }

    @Test
    fun formatSelector_videoOnlyDashStream_mergesBestAudioWithFallback() {
        val fmt = VideoFormatEntity(
            formatId = "137",
            vcodec = "avc1.640028",
            acodec = "none"
        )
        assertEquals("137+bestaudio/137/best", YoutubeDlDownloaderWorker.buildFormatSelector(fmt))
    }

    @Test
    fun formatSelector_muxedFormat_selectsIdWithBestFallback() {
        val fmt = VideoFormatEntity(
            formatId = "22",
            vcodec = "avc1.64001F",
            acodec = "mp4a.40.2"
        )
        assertEquals("22/best", YoutubeDlDownloaderWorker.buildFormatSelector(fmt))
    }

    @Test
    fun isAudioOnlyFormat_ignoresNullAcodec() {
        val fmt = VideoFormatEntity(formatId = "1", vcodec = "none", acodec = "null")
        assertFalse(YoutubeDlDownloaderWorker.isAudioOnlyFormat(fmt, false))
        assertTrue(YoutubeDlDownloaderWorker.isAudioOnlyFormat(fmt, true))

        val audio = VideoFormatEntity(formatId = "140", vcodec = "none", acodec = "mp4a.40.2")
        assertTrue(YoutubeDlDownloaderWorker.isAudioOnlyFormat(audio, false))
    }

    @Test
    fun contentRangeTotalLength_parsedCorrectlyForHttp206() {
        assertEquals(
            8421000L,
            VideoDetectionTabViewModel.parseTotalLengthFromContentRange("bytes 0-65535/8421000")
        )
        assertEquals(
            -1L,
            VideoDetectionTabViewModel.parseTotalLengthFromContentRange("bytes 0-100/*")
        )
        assertEquals(
            8421000L,
            VideoDetectionTabViewModel.resolveEffectiveContentLength(65536L, "bytes 0-65535/8421000")
        )
        assertEquals(
            12878660L,
            VideoDetectionTabViewModel.resolveEffectiveContentLength(12878660L, null)
        )
    }

    @Test
    fun magicBytesSniffer_detectsHlsMpdMp4WebmFlv() {
        val m3u8 = "#EXTM3U\n#EXT-X-VERSION:3".toByteArray(Charsets.ISO_8859_1)
        assertEquals(ContentType.M3U8, VideoUtils.sniffContentTypeFromMagicBytes(m3u8, m3u8.size))

        val mpd = "<?xml version=\"1.0\"?><MPD>".toByteArray(Charsets.ISO_8859_1)
        assertEquals(ContentType.MPD, VideoUtils.sniffContentTypeFromMagicBytes(mpd, mpd.size))

        val mp4 = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '2'.code.toByte())
        assertEquals(ContentType.VIDEO, VideoUtils.sniffContentTypeFromMagicBytes(mp4, mp4.size))

        val webm = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x01, 0x00)
        assertEquals(ContentType.VIDEO, VideoUtils.sniffContentTypeFromMagicBytes(webm, webm.size))

        val flv = "FLV\u0001\u0005".toByteArray(Charsets.ISO_8859_1)
        assertEquals(ContentType.VIDEO, VideoUtils.sniffContentTypeFromMagicBytes(flv, flv.size))

        val urlFallback = byteArrayOf(0x01, 0x02, 0x03)
        assertEquals(
            ContentType.VIDEO,
            VideoUtils.sniffContentTypeFromMagicBytes(urlFallback, urlFallback.size, "https://cdn.example.com/v/clip.mp4?token=1")
        )
    }

    @Test
    fun placeholderTitleDetection_identifiesUrlsAndEmptyTitles() {
        assertTrue(VideoDetectionTabViewModel.isPlaceholderTitle(null))
        assertTrue(VideoDetectionTabViewModel.isPlaceholderTitle(""))
        assertTrue(VideoDetectionTabViewModel.isPlaceholderTitle("no_title"))
        assertTrue(VideoDetectionTabViewModel.isPlaceholderTitle("https://m.bilibili.com/video/BV1EsUozAE2E"))
        assertTrue(VideoDetectionTabViewModel.isPlaceholderTitle("http://m.acfun.cn/v/?ac=49108814"))
        assertFalse(VideoDetectionTabViewModel.isPlaceholderTitle("妈妈，只求你平安喜乐_哔哩哔哩"))
    }
}

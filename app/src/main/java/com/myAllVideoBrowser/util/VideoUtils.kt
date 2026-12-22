package com.myAllVideoBrowser.util

import com.myAllVideoBrowser.ui.main.home.browser.ContentType
import com.myAllVideoBrowser.util.proxy_utils.OkHttpProxyClient
import okhttp3.Headers
import okhttp3.Request

class VideoUtils {
    companion object {
        fun getContentTypeByUrl(
            url: String,
            headers: Headers?,
            okHttpProxyClient: OkHttpProxyClient
        ): ContentType {
            val regex = Regex("\\.(js|css|m4s|ts)$|^blob:")
            if (regex.containsMatchIn(url)) {
                return ContentType.OTHER
            }

            return runCatching {
                val request = Request.Builder()
                    .url(url)
                    .headers(headers ?: Headers.headersOf())
                    .get()
                    .build()

                okHttpProxyClient.getProxyOkHttpClient().newCall(request).execute()
                    .use { response ->
                        val contentTypeStr = response.header("Content-Type")

                        when {
                            contentTypeStr?.contains("mpegurl", ignoreCase = true) == true -> ContentType.M3U8
                            contentTypeStr?.contains("dash", ignoreCase = true) == true -> ContentType.MPD
                            contentTypeStr?.contains("video", ignoreCase = true) == true -> ContentType.VIDEO
                            contentTypeStr?.contains("audio", ignoreCase = true) == true -> ContentType.AUDIO

                            contentTypeStr?.contains("application/octet-stream", ignoreCase = true) == true ||
                                    contentTypeStr.isNullOrBlank() -> {
                                response.body.byteStream().use { stream ->
                                    val buf = ByteArray(32)
                                    val read = stream.read(buf, 0, buf.size)
                                    if (read > 0) sniffContentTypeFromMagicBytes(buf, read, url) else ContentType.OTHER
                                }
                            }

                            else -> ContentType.OTHER
                        }
                    }
            }.getOrDefault(ContentType.OTHER)
        }

        internal fun sniffContentTypeFromMagicBytes(
            bytes: ByteArray,
            length: Int,
            url: String = ""
        ): ContentType {
            val len = minOf(length, bytes.size)
            if (len <= 0) return ContentType.OTHER
            val ascii = String(bytes, 0, len, Charsets.ISO_8859_1)
            val trimmed = ascii.trimStart()
            if (trimmed.startsWith("#EXTM3U")) return ContentType.M3U8
            if (trimmed.contains("<MPD", ignoreCase = true)) return ContentType.MPD
            // ISO Base Media File Format (MP4 / M4V / MOV): bytes[4..7] == "ftyp"
            if (len >= 8 &&
                bytes[4] == 'f'.code.toByte() &&
                bytes[5] == 't'.code.toByte() &&
                bytes[6] == 'y'.code.toByte() &&
                bytes[7] == 'p'.code.toByte()
            ) {
                return ContentType.VIDEO
            }
            // EBML header (WebM / MKV): 1A 45 DF A3
            if (len >= 4 &&
                bytes[0] == 0x1A.toByte() &&
                bytes[1] == 0x45.toByte() &&
                bytes[2] == 0xDF.toByte() &&
                bytes[3] == 0xA3.toByte()
            ) {
                return ContentType.VIDEO
            }
            // FLV header: "FLV"
            if (len >= 3 &&
                bytes[0] == 'F'.code.toByte() &&
                bytes[1] == 'L'.code.toByte() &&
                bytes[2] == 'V'.code.toByte()
            ) {
                return ContentType.VIDEO
            }
            // Fallback for explicit .mp4/.webm/.m3u8 URLs served as octet-stream
            val cleanUrl = url.substringBefore('?').lowercase()
            return when {
                cleanUrl.endsWith(".m3u8") -> ContentType.M3U8
                cleanUrl.endsWith(".mpd") -> ContentType.MPD
                cleanUrl.endsWith(".mp4") || cleanUrl.endsWith(".webm") || cleanUrl.endsWith(".mkv") -> ContentType.VIDEO
                else -> ContentType.OTHER
            }
        }

        fun parseRequestHeadersToMap(headersJson: String): Map<String, String> {
            val map = mutableMapOf<String, String>()
            if (headersJson.isBlank()) return map
            try {
                val cleanedJson = headersJson.replace("\\/", "/")
                val jsonObject = org.json.JSONObject(cleanedJson)

                val requestObj = jsonObject.optJSONObject("request")
                if (requestObj != null) {
                    val keys = requestObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = requestObj.optString(key)
                        if (value.isNotEmpty() && value != "null") {
                            map[key] = value.replace("\\/", "/")
                        }
                    }
                } else {
                    val keys = jsonObject.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key != "type" && key != "response") {
                            val value = jsonObject.optString(key)
                            if (value.isNotEmpty() && value != "null") {
                                map[key] = value.replace("\\/", "/")
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                try {
                    val jsonObject = org.json.JSONObject(headersJson.replace("\\/", "/"))
                    val keys = jsonObject.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key != "type") {
                            val value = jsonObject.optString(key)
                            if (value.isNotEmpty() && value != "null") {
                                map[key] = value.replace("\\/", "/")
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            return map
        }

        fun parseInterceptorType(headersJson: String): String {
            if (headersJson.isBlank()) return "unknown"
            try {
                val cleanedJson = headersJson.replace("\\/", "/")
                val jsonObject = org.json.JSONObject(cleanedJson)
                val type = jsonObject.optString("type", "unknown")
                if (type.isNotEmpty() && type != "null") {
                    return type
                }
            } catch (_: Exception) {
            }
            return "unknown"
        }

        fun parseResponseHeadersToMap(headersJson: String): Map<String, String> {
            val map = mutableMapOf<String, String>()
            if (headersJson.isBlank()) return map
            try {
                val cleanedJson = headersJson.replace("\\/", "/")
                val jsonObject = org.json.JSONObject(cleanedJson)

                val responseObj = jsonObject.optJSONObject("response")
                if (responseObj != null) {
                    val keys = responseObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = responseObj.optString(key)
                        if (value.isNotEmpty() && value != "null") {
                            map["$key"] = value.replace("\\/", "/")
                        }
                    }
                } else {
                    val keys = jsonObject.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key != "request" && key != "type") {
                            val value = jsonObject.optString(key)
                            if (value.isNotEmpty() && value != "null") {
                                map[key] = value.replace("\\/", "/")
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                try {
                    val jsonObject = org.json.JSONObject(headersJson.replace("\\/", "/"))
                    val keys = jsonObject.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = jsonObject.optString(key)
                        if (value.isNotEmpty() && value != "null") {
                            map[key] = value.replace("\\/", "/")
                        }
                    }
                } catch (_: Exception) {
                }
            }
            return map
        }
    }
}
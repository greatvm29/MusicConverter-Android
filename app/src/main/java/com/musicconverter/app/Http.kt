package com.musicconverter.app

import java.net.HttpURLConnection
import java.net.URL

/** Tiny blocking HTTP GET helper. Call from a background thread. */
object Http {

    const val USER_AGENT = "MusicConverterAndroid/1.0 (personal use)"

    class Result(val code: Int, val body: ByteArray)

    fun get(url: String): Result? {
        return try {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                Result(code, stream?.use { it.readBytes() } ?: ByteArray(0))
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Body of a 200 response, or null. */
    fun bytes(url: String): ByteArray? {
        val result = get(url) ?: return null
        return if (result.code == 200) result.body else null
    }

    fun text(url: String): String? = bytes(url)?.toString(Charsets.UTF_8)
}

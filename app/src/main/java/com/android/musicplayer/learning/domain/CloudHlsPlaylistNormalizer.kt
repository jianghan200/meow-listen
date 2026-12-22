package com.android.musicplayer.learning.domain

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Normalizes a Baidu streaming M3U8 response so ExoPlayer can read it from a local
 * cached file: relative segment/key URIs are resolved against the streaming request URL.
 * The access token is only appended to same-host relative URLs that need it.
 */
object CloudHlsPlaylistNormalizer {

    private val URI_ATTRIBUTE = Regex("""URI="([^"]*)"""")

    fun normalize(playlist: String, requestUrl: String): String {
        val base = requestUrl.toHttpUrlOrNull() ?: return playlist
        val token = base.queryParameter("access_token")
        return playlist.lineSequence().joinToString("\n") { raw ->
            val trimmed = raw.trim()
            when {
                trimmed.isEmpty() -> ""
                trimmed.startsWith("#") -> URI_ATTRIBUTE.replace(raw) { match ->
                    val value = match.groupValues[1]
                    val resolved = resolveUrl(value, base, token)
                    if (resolved != null) "URI=\"$resolved\"" else match.value
                }
                else -> resolveUrl(trimmed, base, token) ?: trimmed
            }
        }
    }

    private fun resolveUrl(value: String, base: HttpUrl, token: String?): String? {
        if (value.isBlank()) return null
        if (value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
        ) {
            return value
        }
        val resolved = base.resolve(value) ?: return null
        return if (token != null && resolved.host == base.host &&
            resolved.queryParameter("access_token") == null
        ) {
            resolved.newBuilder().addQueryParameter("access_token", token).build().toString()
        } else {
            resolved.toString()
        }
    }
}

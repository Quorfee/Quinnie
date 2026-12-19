package com.quorfee.quinnie.forge.github

import java.util.concurrent.ConcurrentHashMap

internal data class CachedHttpResponse(
    val etag: String,
    val body: String,
    val nextPageUrl: String?,
)

/**
 * Thread-safe in-memory ETag cache so conditional `If-None-Match` GET requests
 * receiving `304 Not Modified` reuse cached bodies without consuming GitHub rate limits.
 */
internal class ETagCache {
    private val entries = ConcurrentHashMap<String, CachedHttpResponse>()

    fun get(url: String): CachedHttpResponse? = entries[url]

    fun put(url: String, response: CachedHttpResponse) {
        entries[url] = response
    }

    fun clear() {
        entries.clear()
    }
}

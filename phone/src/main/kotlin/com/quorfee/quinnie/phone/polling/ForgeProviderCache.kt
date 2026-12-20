package com.quorfee.quinnie.phone.polling

import com.quorfee.quinnie.phone.forge.ForgeProviderFactory
import com.quorfee.quinnie.shared.provider.ForgeProvider
import java.util.concurrent.ConcurrentHashMap

/**
 * Reuses [ForgeProvider] instances per `(profileId, forgeId)` so internal HTTP `ETag` caches
 * stay warm across consecutive foreground polls (T1.4.1, R8).
 */
class ForgeProviderCache(
    private val delegate: ForgeProviderFactory,
) {
    private data class CacheKey(val profileId: String, val forgeId: String)

    private val providers = ConcurrentHashMap<CacheKey, ForgeProvider>()

    fun getOrCreate(
        profileId: String,
        forgeId: String,
        tokenProvider: suspend () -> String,
    ): ForgeProvider {
        val key = CacheKey(profileId = profileId, forgeId = forgeId.trim().lowercase())
        return providers.computeIfAbsent(key) {
            delegate.create(forgeId, tokenProvider)
        }
    }

    /** Clears cached provider(s) for [profileId] (e.g. after token rotation or profile deletion). */
    fun invalidate(profileId: String) {
        providers.keys.removeIf { it.profileId == profileId }
    }

    fun clear() {
        providers.clear()
    }
}

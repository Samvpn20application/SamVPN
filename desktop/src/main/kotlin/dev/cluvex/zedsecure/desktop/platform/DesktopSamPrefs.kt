package dev.cluvex.zedsecure.desktop.platform

import dev.cluvex.zedsecure.platform.KeyValueStore

/**
 * SamVPN's small flags (the first-run intro is done, today's notice was shown, the dismissed
 * announcement). The shared default keeps them in memory only, so on desktop they were gone after
 * every restart and the intro came back each time; here they live in `samvpn_extra.properties`.
 */
class DesktopSamPrefs(private val store: KeyValueStore) {
    fun get(key: String): String? = runCatching { store.getString(key) }.getOrNull()

    fun set(key: String, value: String?) {
        runCatching { store.putString(key, value) }
    }

    companion object {
        const val FILE = "samvpn_extra"
    }
}

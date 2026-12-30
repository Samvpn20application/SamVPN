package dev.cluvex.zedsecure.ui.settings

import kotlinx.coroutines.flow.MutableStateFlow

/** Asks the app to open a Settings page (e.g. from the VPN notification's Guardian button). */
object SettingsNavBus {
    val pending = MutableStateFlow<SettingsPage?>(null)
    fun open(page: SettingsPage) { pending.value = page }
    fun openByName(name: String?) {
        SettingsPage.entries.firstOrNull { it.name == name }?.let(::open)
    }
}

package dev.cluvex.zedsecure.platform

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/** Android TV detection: UI mode television, or the leanback feature (some TV boxes report a normal UI mode). */
object TvDetect {
    fun isTv(context: Context): Boolean = runCatching {
        val ui = context.getSystemService(UiModeManager::class.java)
        ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION ||
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }.getOrDefault(false)
}

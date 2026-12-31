package dev.cluvex.zedsecure.update

import android.app.Application
import org.robolectric.RuntimeEnvironment
import dev.cluvex.zedsecure.core.SamUpdater
import dev.cluvex.zedsecure.data.update.UpdateInfo
import dev.cluvex.zedsecure.platform.TvDetect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric: TV detection from the television UI mode, and SamUpdater.assetUrl picking the TV APK on TV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SamUpdaterTvTest {
    private val base = "https://github.com/Samvpn20application/SamVPN/releases/download/v1.0.1"
    private val info = UpdateInfo(
        versionName = "1.0.1",
        releaseNotes = "",
        downloadUrl = "$base/SamVPN-1.0.1-universal.apk",
        assets = mapOf(
            "SamVPN-1.0.1-TV.apk" to "$base/SamVPN-1.0.1-TV.apk",
            "SamVPN-1.0.1-arm64-v8a.apk" to "$base/SamVPN-1.0.1-arm64-v8a.apk",
            "SamVPN-1.0.1-armeabi-v7a.apk" to "$base/SamVPN-1.0.1-armeabi-v7a.apk",
            "SamVPN-1.0.1-x86_64.apk" to "$base/SamVPN-1.0.1-x86_64.apk",
            "SamVPN-1.0.1-universal.apk" to "$base/SamVPN-1.0.1-universal.apk",
        ),
        versionCode = 11,
        tag = "v1.0.1",
    )

    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test
    @Config(qualifiers = "television")
    fun televisionUiModeIsDetectedAsTv() {
        assertTrue(TvDetect.isTv(ctx))
    }

    @Test
    fun phoneIsNotTv() {
        assertFalse(TvDetect.isTv(ctx))
    }

    @Test
    @Config(qualifiers = "television")
    fun updaterPicksTvApkOnTv() {
        val updater = SamUpdater(ctx)
        assertEquals("$base/SamVPN-1.0.1-TV.apk", updater.assetUrl(info, tv = TvDetect.isTv(ctx)))
    }

    @Test
    fun updaterPicksAbiSplitOnPhone() {
        val url = SamUpdater(ctx).assetUrl(info, tv = TvDetect.isTv(ctx))
        assertTrue("phone must not get the TV APK: $url", url != null && !url.endsWith("-TV.apk"))
    }
}

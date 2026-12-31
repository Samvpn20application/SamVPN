package dev.cluvex.zedsecure.update

import dev.cluvex.zedsecure.data.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM tests: the updater picks SamVPN-<v>-TV.apk on Android TV and the ABI split / universal APK elsewhere. */
class UpdateCheckerTvAssetTest {
    private val base = "https://github.com/Samvpn20application/SamVPN/releases/download/v1.0.1"
    private val assets = mapOf(
        "SamVPN-1.0.1-TV.apk" to "$base/SamVPN-1.0.1-TV.apk",
        "SamVPN-1.0.1-arm64-v8a.apk" to "$base/SamVPN-1.0.1-arm64-v8a.apk",
        "SamVPN-1.0.1-armeabi-v7a.apk" to "$base/SamVPN-1.0.1-armeabi-v7a.apk",
        "SamVPN-1.0.1-universal.apk" to "$base/SamVPN-1.0.1-universal.apk",
    )

    @Test
    fun tvPicksTvAsset() {
        assertEquals(
            "$base/SamVPN-1.0.1-TV.apk",
            UpdateChecker.pickApkAsset(assets, "1.0.1", tv = true, abis = listOf("armeabi-v7a", "armeabi")),
        )
    }

    @Test
    fun tvPicksTvAssetEvenOnArm64() {
        assertEquals(
            "$base/SamVPN-1.0.1-TV.apk",
            UpdateChecker.pickApkAsset(assets, "1.0.1", tv = true, abis = listOf("arm64-v8a", "armeabi-v7a")),
        )
    }

    @Test
    fun phoneNeverPicksTvAsset() {
        assertEquals(
            "$base/SamVPN-1.0.1-arm64-v8a.apk",
            UpdateChecker.pickApkAsset(assets, "1.0.1", tv = false, abis = listOf("arm64-v8a", "armeabi-v7a")),
        )
    }

    @Test
    fun tvFallsBackToAbiSplitWhenReleaseHasNoTvAsset() {
        val noTv = assets - "SamVPN-1.0.1-TV.apk"
        assertEquals(
            "$base/SamVPN-1.0.1-armeabi-v7a.apk",
            UpdateChecker.pickApkAsset(noTv, "1.0.1", tv = true, abis = listOf("armeabi-v7a")),
        )
    }

    @Test
    fun tvFallsBackToUniversalThenToDirectApkLink() {
        val onlyUniversal = mapOf("SamVPN-1.0.1-universal.apk" to "$base/SamVPN-1.0.1-universal.apk")
        assertEquals(
            "$base/SamVPN-1.0.1-universal.apk",
            UpdateChecker.pickApkAsset(onlyUniversal, "1.0.1", tv = true, abis = listOf("x86")),
        )
        assertEquals("$base/x.apk", UpdateChecker.pickApkAsset(emptyMap(), "1.0.1", true, emptyList(), "$base/x.apk"))
        assertNull(UpdateChecker.pickApkAsset(emptyMap(), "1.0.1", true, emptyList(), "https://github.com/x/releases/latest"))
    }

    @Test
    fun tvAssetOfAnotherVersionIsIgnored() {
        val old = mapOf("SamVPN-1.0.0-TV.apk" to "$base/SamVPN-1.0.0-TV.apk")
        assertNull(UpdateChecker.pickApkAsset(old, "1.0.1", tv = true, abis = emptyList()))
    }

    @Test
    fun parsedGitHubReleaseKeepsTvAssetAndTvPicksIt() {
        val json = """
            {"tag_name":"v1.0.1","html_url":"https://github.com/Samvpn20application/SamVPN/releases/tag/v1.0.1",
             "body":"<!-- versionCode: 11 -->\n### What's new\n- TV fixes\n",
             "assets":[
               {"name":"SamVPN-1.0.1-arm64-v8a.apk","browser_download_url":"$base/SamVPN-1.0.1-arm64-v8a.apk"},
               {"name":"SamVPN-1.0.1-TV.apk","browser_download_url":"$base/SamVPN-1.0.1-TV.apk"},
               {"name":"SamVPN-1.0.1-universal.apk","browser_download_url":"$base/SamVPN-1.0.1-universal.apk"}
             ]}
        """.trimIndent()
        val info = UpdateChecker.parseGitHubRelease(json, listOf("arm64-v8a"))
        assertNotNull(info)
        info!!
        assertEquals("1.0.1", info.versionName)
        assertEquals(11, info.versionCode)
        assertEquals("$base/SamVPN-1.0.1-TV.apk", info.assets["SamVPN-1.0.1-TV.apk"])
        assertEquals(
            "$base/SamVPN-1.0.1-TV.apk",
            UpdateChecker.pickApkAsset(info.assets, info.versionName, tv = true, abis = listOf("arm64-v8a"), fallback = info.downloadUrl),
        )
        assertEquals(
            "$base/SamVPN-1.0.1-arm64-v8a.apk",
            UpdateChecker.pickApkAsset(info.assets, info.versionName, tv = false, abis = listOf("arm64-v8a"), fallback = info.downloadUrl),
        )
    }
}

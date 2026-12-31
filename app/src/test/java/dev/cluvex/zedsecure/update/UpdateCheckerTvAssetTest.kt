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

    /** The v1.0.1 release as the updater reads it after this fix (every asset name as published). */
    private val releaseAfterFix = """
        {"tag_name":"v1.0.1","draft":false,"prerelease":false,
         "html_url":"https://github.com/Samvpn20application/SamVPN/releases/tag/v1.0.1",
         "body":"## سام وی‌پی‌ان ۱.۰.۱\n\n### What's new\n- TV fixes\n\n<sub>AGPL</sub>\n\n<!-- versionCode: $NEW_CODE -->\n",
         "assets":[
           {"name":"SamVPN-1.0.1-arm64-v8a.apk","browser_download_url":"$base/SamVPN-1.0.1-arm64-v8a.apk"},
           {"name":"SamVPN-1.0.1-armeabi-v7a.apk","browser_download_url":"$base/SamVPN-1.0.1-armeabi-v7a.apk"},
           {"name":"SamVPN-1.0.1-TV.apk","browser_download_url":"$base/SamVPN-1.0.1-TV.apk"},
           {"name":"SamVPN-1.0.1-universal.apk","browser_download_url":"$base/SamVPN-1.0.1-universal.apk"},
           {"name":"SamVPN-1.0.1-x86_64.apk","browser_download_url":"$base/SamVPN-1.0.1-x86_64.apk"},
           {"name":"SamVPN-Windows-x64.msi","browser_download_url":"$base/SamVPN-Windows-x64.msi"},
           {"name":"SamVPN-Linux-x64.deb","browser_download_url":"$base/SamVPN-Linux-x64.deb"}
         ]}
    """.trimIndent()

    @Test
    fun oldInstallsSeeTheFixAndPickTheirAsset() {
        val info = UpdateChecker.parseGitHubRelease(releaseAfterFix, listOf("arm64-v8a", "armeabi-v7a"))!!
        assertEquals(NEW_CODE, info.versionCode)
        // Every existing install has versionName 1.0.1, so only the versionCode can announce the fix.
        for (installed in listOf(7, 8, 9, 10)) {
            assertEquals("install at versionCode $installed must see the update", true, UpdateChecker.isNewer(info, "1.0.1", installed))
        }
        assertEquals("the fixed build itself must not see an update", false, UpdateChecker.isNewer(info, "1.0.1", NEW_CODE))
        // TV (old code 10) -> the TV APK; phones -> their ABI split, then universal; never the desktop files.
        assertEquals("$base/SamVPN-1.0.1-TV.apk", UpdateChecker.pickApkAsset(info.assets, "1.0.1", tv = true, abis = listOf("armeabi-v7a", "armeabi")))
        assertEquals("$base/SamVPN-1.0.1-TV.apk", UpdateChecker.pickApkAsset(info.assets, "1.0.1", tv = true, abis = listOf("x86_64")))
        assertEquals("$base/SamVPN-1.0.1-arm64-v8a.apk", UpdateChecker.pickApkAsset(info.assets, "1.0.1", tv = false, abis = listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("$base/SamVPN-1.0.1-armeabi-v7a.apk", UpdateChecker.pickApkAsset(info.assets, "1.0.1", tv = false, abis = listOf("armeabi-v7a", "armeabi")))
        assertEquals("$base/SamVPN-1.0.1-x86_64.apk", UpdateChecker.pickApkAsset(info.assets, "1.0.1", tv = false, abis = listOf("x86_64")))
        assertEquals("$base/SamVPN-1.0.1-universal.apk", UpdateChecker.pickApkAsset(info.assets, "1.0.1", tv = false, abis = listOf("mips")))
    }

    @Test
    fun buildVersionCodeMatchesTheReleaseMarker() {
        // The app being built must carry the code the release body announces, or installs loop on "update".
        assertEquals(NEW_CODE, dev.cluvex.zedsecure.BuildConfig.VERSION_CODE)
        assertEquals("1.0.1", dev.cluvex.zedsecure.BuildConfig.VERSION_NAME)
    }

    companion object {
        /** versionCode of this fix; the v1.0.1 release body carries `<!-- versionCode: 11 -->`. */
        const val NEW_CODE = 11
    }
}

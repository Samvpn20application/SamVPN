package dev.cluvex.zedsecure.core

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import dev.cluvex.zedsecure.data.update.UpdateChecker
import dev.cluvex.zedsecure.data.update.UpdateInfo
import dev.cluvex.zedsecure.ui.platform.UpdateDownloadState
import dev.cluvex.zedsecure.ui.platform.UpdateDownloadStatus
import dev.cluvex.zedsecure.ui.platform.UpdateInstallProblem
import java.io.File

/**
 * SamVPN in-app updater: downloads the right APK with DownloadManager (survives the app being closed, shows a
 * system notification), remembers the download in prefs so it resumes after a restart, verifies the APK's package
 * name and signing certificate against the installed app, then opens the system package installer.
 */
class SamUpdater(context: Context) {
    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("samvpn_extra", Context.MODE_PRIVATE)
    private val dm get() = ctx.getSystemService(DownloadManager::class.java)

    private fun file(): File = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(ctx.filesDir, "updates"), "SamVPN-update.apk")

    /** The asset for this device: the TV file on TV, else the ABI split, else universal. */
    fun assetUrl(info: UpdateInfo, tv: Boolean): String? =
        UpdateChecker.pickApkAsset(info.assets, info.versionName, tv, Build.SUPPORTED_ABIS.toList(), info.downloadUrl)

    fun start(info: UpdateInfo, tv: Boolean): Boolean = runCatching {
        val url = assetUrl(info, tv) ?: return false
        cancel()
        val target = file().apply { parentFile?.mkdirs(); delete() }
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle("SamVPN ${info.versionName}")
            .setDescription("دانلود به‌روزرسانی سام وی‌پی‌ان")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(target))
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
        val id = dm?.enqueue(request) ?: return false
        prefs.edit()
            .putLong(KEY_ID, id)
            .putString(KEY_NAME, info.versionName)
            .putInt(KEY_CODE, info.versionCode)
            .putString(KEY_NOTES, info.releaseNotes)
            .putString(KEY_TAG, info.tag)
            .putString(KEY_URL, info.downloadUrl)
            .apply()
        true
    }.getOrDefault(false)

    fun state(): UpdateDownloadState? {
        val id = prefs.getLong(KEY_ID, -1L).takeIf { it >= 0 } ?: return null
        val key = "${prefs.getString(KEY_NAME, "")} (${prefs.getInt(KEY_CODE, 0)})"
        return runCatching {
            dm?.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (!c.moveToFirst()) return@use UpdateDownloadState(UpdateDownloadStatus.Failed, 0, 0, key)
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                val s = when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> if (file().isFile) UpdateDownloadStatus.Done else UpdateDownloadStatus.Failed
                    DownloadManager.STATUS_FAILED -> UpdateDownloadStatus.Failed
                    else -> UpdateDownloadStatus.Running
                }
                UpdateDownloadState(s, done.coerceAtLeast(0), total.coerceAtLeast(0), key)
            }
        }.getOrNull()
    }

    fun pending(): UpdateInfo? {
        if (prefs.getLong(KEY_ID, -1L) < 0) return null
        val info = UpdateInfo(
            versionName = prefs.getString(KEY_NAME, null) ?: return null,
            releaseNotes = prefs.getString(KEY_NOTES, "").orEmpty(),
            downloadUrl = prefs.getString(KEY_URL, null),
            versionCode = prefs.getInt(KEY_CODE, 0),
            tag = prefs.getString(KEY_TAG, "").orEmpty(),
        )
        if (!UpdateChecker.isNewer(info)) {
            cancel() // already installed: forget it
            return null
        }
        if (state()?.status == UpdateDownloadStatus.Failed) return null
        return info
    }

    fun cancel() {
        val id = prefs.getLong(KEY_ID, -1L)
        if (id >= 0) runCatching { dm?.remove(id) }
        prefs.edit().remove(KEY_ID).apply()
        runCatching { file().delete() }
    }

    fun install(installedCertSha256: String?): UpdateInstallProblem? {
        val apk = file()
        if (!apk.isFile || apk.length() < 1_000_000) return UpdateInstallProblem.Missing
        if (!verify(apk, installedCertSha256)) {
            runCatching { apk.delete() }
            return UpdateInstallProblem.Signature
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            // Some Android TV builds have no per-app "unknown sources" screen: fall back to app details,
            // then to the security settings, so the remote always lands somewhere it can grant it.
            val pkg = Uri.parse("package:${ctx.packageName}")
            listOf(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkg),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg),
                Intent(Settings.ACTION_SECURITY_SETTINGS),
            ).firstOrNull { intent ->
                runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
            }
            return UpdateInstallProblem.Permission
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            null
        }.getOrDefault(UpdateInstallProblem.Missing)
    }

    @Suppress("DEPRECATION")
    private fun verify(apk: File, installed: String?): Boolean = runCatching {
        if (installed == null) return false
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
        if (info.packageName != ctx.packageName) return false
        val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { si -> if (si.hasMultipleSigners()) si.apkContentsSigners.toList() else si.signingCertificateHistory.toList() }
                ?: info.signatures?.toList()
        } else {
            info.signatures?.toList()
        }.orEmpty().ifEmpty {
            pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNATURES)?.signatures?.toList().orEmpty()
        }
        certs.any { cert ->
            java.security.MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) } == installed
        }
    }.getOrDefault(false)

    private companion object {
        const val KEY_ID = "upd_download_id"
        const val KEY_NAME = "upd_version_name"
        const val KEY_CODE = "upd_version_code"
        const val KEY_NOTES = "upd_notes"
        const val KEY_TAG = "upd_tag"
        const val KEY_URL = "upd_url"
    }
}

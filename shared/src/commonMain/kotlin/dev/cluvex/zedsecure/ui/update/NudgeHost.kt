@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.cluvex.zedsecure.ui.update

import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cluvex.zedsecure.core.VpnManager
import dev.cluvex.zedsecure.data.update.Distribution
import dev.cluvex.zedsecure.data.update.NudgePolicy
import dev.cluvex.zedsecure.data.update.UpdateChecker
import dev.cluvex.zedsecure.data.update.UpdateInfo
import dev.cluvex.zedsecure.domain.model.AppSettings
import dev.cluvex.zedsecure.domain.model.ConnectionState
import dev.cluvex.zedsecure.platform.AppInfo
import dev.cluvex.zedsecure.platform.currentTimeMillis
import dev.cluvex.zedsecure.shared.resources.Res
import dev.cluvex.zedsecure.shared.resources.*
import kotlinx.coroutines.launch
import dev.cluvex.zedsecure.ui.platform.LocalPlatform
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import dev.cluvex.zedsecure.ui.platform.appVerticalScroll

@Composable
fun NudgeHost(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
) {
    val platform = LocalPlatform.current
    val status by VpnManager.status.collectAsStateWithLifecycle()
    val busy = status.state == ConnectionState.Connecting ||
        status.state == ConnectionState.Reconnecting ||
        status.state == ConnectionState.Disconnecting

    var pendingUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var showRate by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        platform.pendingUpdateInfo()?.let { pendingUpdate = it }
    }

    LaunchedEffect(settings.lastUpdateCheckMs, settings.autoCheckUpdates) {
        val now = currentTimeMillis()
        if (!settings.autoCheckUpdates) return@LaunchedEffect
        if (settings.lastUpdateCheckMs != 0L && now - settings.lastUpdateCheckMs in 0 until NudgePolicy.UPDATE_CHECK_INTERVAL_MS) return@LaunchedEffect

        onUpdateSettings { it.copy(lastUpdateCheckMs = now) }
        val socks = if (VpnManager.status.value.state == ConnectionState.Connected) {
            VpnManager.activeSocksPort
        } else {
            null
        }
        val info = UpdateChecker.fetchLatest(
            platform.distribution,
            platform.deviceAbis,
            socks,
            settings.language.tag ?: "en",
        ) ?: return@LaunchedEffect
        if (!UpdateChecker.isNewer(info)) return@LaunchedEffect
        val snoozed = info.key == settings.dismissedUpdateVersion &&
            now - settings.dismissedUpdateAtMs < NudgePolicy.UPDATE_DISMISS_SNOOZE_MS
        if (!snoozed) pendingUpdate = info
    }

    LaunchedEffect(settings.successfulConnections, settings.ratePromptLastShownMs) {
        if (platform.distribution != Distribution.PlayStore) return@LaunchedEffect
        if (settings.rateNeverAsk) return@LaunchedEffect
        if (settings.successfulConnections < NudgePolicy.RATE_MIN_CONNECTIONS) return@LaunchedEffect
        val now = currentTimeMillis()
        if (now - settings.ratePromptLastShownMs < NudgePolicy.RATE_INTERVAL_MS) return@LaunchedEffect
        showRate = true
        onUpdateSettings { it.copy(ratePromptLastShownMs = now) }
    }

    val update = pendingUpdate
    if (update != null && !busy) {
        UpdateDialog(
            info = update,
            onDismiss = {
                pendingUpdate = null
                onUpdateSettings {
                    it.copy(
                        dismissedUpdateVersion = update.key,
                        dismissedUpdateAtMs = currentTimeMillis(),
                    )
                }
            },
        )
    }

    if (showRate && !busy && pendingUpdate == null) {
        RateDialog(
            onDismiss = { showRate = false },
            onNever = {
                showRate = false
                onUpdateSettings { it.copy(rateNeverAsk = true) }
            },
        )
    }
}

@Composable
fun UpdateDialog(info: UpdateInfo, onDismiss: () -> Unit) {
    val platform = LocalPlatform.current
    val inApp = platform.supportsInAppUpdate
    var dl by remember { mutableStateOf(platform.updateDownloadState()?.takeIf { it.versionKey == "${info.versionName} (${info.versionCode})" }) }
    var pollKey by remember { mutableStateOf(if (dl != null) 1 else 0) }
    var problem by remember { mutableStateOf<String?>(null) }
    var autoInstalled by remember { mutableStateOf(false) }
    val pageUrl = if (info.tag.isNotBlank()) "${dev.cluvex.zedsecure.data.update.GitHubReleases.PROJECT_URL}/releases/tag/${info.tag}"
    else dev.cluvex.zedsecure.data.update.GitHubReleases.LATEST_URL

    fun install() {
        problem = when (platform.installDownloadedUpdate()) {
            null -> null
            dev.cluvex.zedsecure.ui.platform.UpdateInstallProblem.Permission ->
                "برای نصب، در صفحه‌ای که باز شد «اجازه نصب از این منبع» را برای سام وی‌پی‌ان روشن کنید، برگردید و «نصب» را بزنید."
            dev.cluvex.zedsecure.ui.platform.UpdateInstallProblem.Signature ->
                "فایل دانلودشده امضای سام وی‌پی‌ان را ندارد و حذف شد. از گیت‌هاب دانلود کنید."
            dev.cluvex.zedsecure.ui.platform.UpdateInstallProblem.Missing ->
                "فایل به‌روزرسانی پیدا نشد. دوباره دانلود کنید."
        }
    }

    LaunchedEffect(pollKey) {
        while (pollKey > 0) {
            val s = platform.updateDownloadState()
            dl = s
            if (s?.status == dev.cluvex.zedsecure.ui.platform.UpdateDownloadStatus.Done && !autoInstalled) {
                autoInstalled = true
                install()
            }
            if (s == null || s.status != dev.cluvex.zedsecure.ui.platform.UpdateDownloadStatus.Running) break
            kotlinx.coroutines.delay(500)
        }
    }

    val inAppFocus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
    // TV / D-pad: the primary action («به‌روزرسانی داخل برنامه», later «نصب») always gets focus.
    val tvMode = dev.cluvex.zedsecure.ui.tv.LocalTv.current != null
    val tvFocusMod = if (tvMode) Modifier.focusRequester(inAppFocus) else Modifier
    LaunchedEffect(if (tvMode) dl?.status else Unit) {
        if (dl?.status == dev.cluvex.zedsecure.ui.platform.UpdateDownloadStatus.Running) return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        runCatching { inAppFocus.requestFocus() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(Res.drawable.ic_download),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
        title = { Text(stringResource(Res.string.update_available_title)) },
        text = { dev.cluvex.zedsecure.ui.tv.TvFocusHost {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    VersionPill(if (info.versionCode > 0 && AppInfo.versionCode > 0) "${AppInfo.versionName} (${AppInfo.versionCode})" else AppInfo.versionName, MaterialTheme.colorScheme.surfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text("→", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(8.dp))
                    VersionPill(if (AppInfo.versionCode > 0) info.key else info.versionName, MaterialTheme.colorScheme.primaryContainer)
                }
                if (info.releaseNotes.isNotBlank()) {
                    Spacer(Modifier.padding(top = 12.dp))
                    Text(
                        stringResource(Res.string.update_whats_new),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.padding(top = 4.dp))
                    Box(Modifier.heightIn(max = 220.dp).appVerticalScroll(rememberScrollState())) {
                        Text(info.releaseNotes, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                dl?.let { s ->
                    Spacer(Modifier.padding(top = 14.dp))
                    val frac = if (s.total > 0) (s.downloaded.toFloat() / s.total).coerceIn(0f, 1f) else 0f
                    when (s.status) {
                        dev.cluvex.zedsecure.ui.platform.UpdateDownloadStatus.Running -> {
                            if (s.total > 0) {
                                androidx.compose.material3.LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                            } else {
                                androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Spacer(Modifier.padding(top = 6.dp))
                            Text(
                                "در حال دانلود ${(frac * 100).toInt()}٪ — ${mb(s.downloaded)} از ${if (s.total > 0) mb(s.total) else "؟"} مگابایت",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text("می‌توانید برنامه را ببندید؛ دانلود در پس‌زمینه ادامه دارد.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        dev.cluvex.zedsecure.ui.platform.UpdateDownloadStatus.Done ->
                            Text("دانلود کامل شد (${mb(s.downloaded)} مگابایت). «نصب» را بزنید.", style = MaterialTheme.typography.bodySmall)
                        dev.cluvex.zedsecure.ui.platform.UpdateDownloadStatus.Failed ->
                            Text("دانلود ناموفق بود. اینترنت را بررسی و دوباره امتحان کنید یا از گیت‌هاب دانلود کنید.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                problem?.let {
                    Spacer(Modifier.padding(top = 10.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        } },
        confirmButton = { dev.cluvex.zedsecure.ui.tv.TvFocusHost {
            val s = dl
            when {
                !inApp -> Button(modifier = tvFocusMod, onClick = { platform.openUri(pageUrl); onDismiss() }) { Text("دانلود از گیت‌هاب") }
                s?.status == dev.cluvex.zedsecure.ui.platform.UpdateDownloadStatus.Done -> Button(modifier = tvFocusMod, onClick = { install() }) { Text("نصب") }
                s?.status == dev.cluvex.zedsecure.ui.platform.UpdateDownloadStatus.Running -> Button(onClick = {}, enabled = false) { Text("در حال دانلود…") }
                else -> Button(modifier = Modifier.focusRequester(inAppFocus), onClick = {
                    problem = null
                    autoInstalled = false
                    if (platform.startUpdateDownload(info)) {
                        dl = platform.updateDownloadState()
                        pollKey++
                    } else {
                        problem = "فایل مناسب این دستگاه در صفحهٔ انتشار پیدا نشد. از گیت‌هاب دانلود کنید."
                    }
                }) { Text("به‌روزرسانی داخل برنامه") }
            }
        } },
        dismissButton = { dev.cluvex.zedsecure.ui.tv.TvFocusHost {
            Row {
                if (inApp) TextButton(onClick = { platform.openUri(pageUrl) }) { Text("دانلود از گیت‌هاب") }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.update_action_later)) }
            }
        } },
    )
}

private fun mb(bytes: Long): String {
    val tenths = (bytes * 10 / 1_048_576L)
    return "${tenths / 10}.${tenths % 10}"
}

@Composable
private fun VersionPill(version: String, container: androidx.compose.ui.graphics.Color) {
    Surface(shape = RoundedCornerShape(50), color = container) {
        Text(
            version,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun RateDialog(onDismiss: () -> Unit, onNever: () -> Unit) {
    val platform = LocalPlatform.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(5) {
                    Icon(
                        painterResource(Res.drawable.ic_star),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
        title = { Text(stringResource(Res.string.rate_prompt_title)) },
        text = { dev.cluvex.zedsecure.ui.tv.TvFocusHost { Text(stringResource(Res.string.rate_prompt_body)) } },
        confirmButton = { dev.cluvex.zedsecure.ui.tv.TvFocusHost {
            Button(onClick = { platform.openStorePage(); onDismiss() }) {
                Text(stringResource(Res.string.rate_action_rate))
            }
        } },
        dismissButton = { dev.cluvex.zedsecure.ui.tv.TvFocusHost {
            Row {
                TextButton(onClick = onNever) { Text(stringResource(Res.string.rate_action_never)) }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.rate_action_later)) }
            }
        } },
    )
}

@Composable
fun ManualUpdateCheckHost(
    settings: AppSettings,
    trigger: Int,
    onFinished: () -> Unit,
) {
    val platform = LocalPlatform.current
    var found by remember { mutableStateOf<UpdateInfo?>(null) }
    val upToDate = stringResource(Res.string.update_up_to_date)
    val failed = stringResource(Res.string.update_check_failed)

    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        val socks = if (VpnManager.status.value.state == ConnectionState.Connected) {
            VpnManager.activeSocksPort
        } else {
            null
        }
        val info = UpdateChecker.fetchLatest(
            platform.distribution,
            platform.deviceAbis,
            socks,
            settings.language.tag ?: "en",
        )
        when {
            info == null -> platform.toast(failed)
            UpdateChecker.isNewer(info) -> found = info
            else -> platform.toast("$upToDate (${AppInfo.versionName})")
        }
        onFinished()
    }

    found?.let { UpdateDialog(info = it, onDismiss = { found = null }) }
}

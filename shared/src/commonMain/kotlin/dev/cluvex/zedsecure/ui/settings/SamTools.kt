@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.cluvex.zedsecure.ui.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cluvex.zedsecure.core.LogBus
import dev.cluvex.zedsecure.core.VpnManager
import dev.cluvex.zedsecure.domain.config.GuardianCategory
import dev.cluvex.zedsecure.domain.model.AppSettings
import dev.cluvex.zedsecure.platform.AppInfo
import dev.cluvex.zedsecure.platform.currentTimeMillis
import dev.cluvex.zedsecure.shared.resources.*
import dev.cluvex.zedsecure.shared.resources.Res
import dev.cluvex.zedsecure.ui.format.ltrIsolate
import dev.cluvex.zedsecure.ui.platform.LocalPlatform
import dev.cluvex.zedsecure.ui.platform.Platform
import dev.cluvex.zedsecure.ui.sam.SamLinks
import dev.cluvex.zedsecure.ui.sam.SamPalette
import dev.cluvex.zedsecure.ui.sam.SamStyles
import dev.cluvex.zedsecure.ui.sam.SamSubs
import dev.cluvex.zedsecure.ui.sam.SamTypes
import dev.cluvex.zedsecure.ui.sam.SamUsage
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

// ---------------------------------------------------------------- «امنیت و ابزارها»

/** Settings › «امنیت و ابزارها»: Guardian, service access test and the problem report, shared by every design. */
@Composable
internal fun SecurityToolsPage(
    settings: AppSettings,
    contentPadding: PaddingValues,
    modifier: Modifier,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onOpen: (SettingsPage) -> Unit = {},
) {
    var guardianOpen by remember { mutableStateOf(false) }
    var serviceTestOpen by remember { mutableStateOf(false) }
    if (guardianOpen) GuardianSheet(settings = settings, onUpdate = onUpdate, onDismiss = { guardianOpen = false })
    if (serviceTestOpen) ServiceAccessSheet(onDismiss = { serviceTestOpen = false })
    SettingsPageScaffold(
        title = stringResource(Res.string.sam_sec_title),
        subtitle = stringResource(Res.string.sam_sec_subtitle),
        art = SettingsArts.Security,
        contentPadding = contentPadding,
        modifier = modifier,
    ) {
        SettingsGroup {
            SettingsMenuRow(
                title = stringResource(Res.string.guardian_entry_title),
                subtitle = stringResource(
                    Res.string.sam_guardian_sub,
                    GuardianCategory.enabled(settings).size.toString(),
                    GuardianCategory.entries.size.toString(),
                ),
                art = SettingsArts.Guardian,
            ) { guardianOpen = true }
            SettingsMenuRow(
                title = stringResource(Res.string.svc_test_title),
                subtitle = stringResource(Res.string.svc_test_desc),
                art = SettingsArts.ServiceTest,
            ) { serviceTestOpen = true }
            ReportProblemRow()
        }
        SettingsGroup("به‌روزرسانی") {
            SettingsSwitchRow(
                title = "بررسی خودکار به‌روزرسانی",
                summary = "هنگام باز شدن برنامه (حداکثر هر ۱۲ ساعت) نسخهٔ جدید بررسی می‌شود",
                checked = settings.autoCheckUpdates,
                onCheckedChange = { on -> onUpdate { it.copy(autoCheckUpdates = on) } },
            )
        }
        SettingsGroup(tvTransferTitle()) {
            SettingsMenuRow(
                title = tvTransferTitle(),
                subtitle = "ارسال اشتراک و سرورها به تلویزیون با اسکن QR",
                art = SettingsArts.Tv,
            ) { onOpen(SettingsPage.TvSend) }
            SettingsMenuRow(
                title = "دریافت از گوشی",
                subtitle = "روی تلویزیون: نمایش QR برای دریافت از گوشی",
                art = SettingsArts.Tv,
            ) { onOpen(SettingsPage.TvReceive) }
        }
    }
}

/** «گزارش مشکل»: builds a support report, copies it and opens the support bot. */
@Composable
internal fun ReportProblemRow() {
    val platform = LocalPlatform.current
    val repo = LocalBackupRepository.current
    val copied = stringResource(Res.string.sam_report_copied)
    SettingsMenuRow(
        title = stringResource(Res.string.sam_report_title),
        subtitle = stringResource(Res.string.sam_report_sub),
        art = SettingsArts.Report,
    ) {
        val active = runCatching { repo?.activeProfile() }.getOrNull()
        val text = SamReport.build(
            platform = platform,
            serverName = active?.name,
            protocol = active?.let { p -> listOf(p.protocol, p.transportLabel).filter { it.isNotBlank() }.distinct().joinToString(" · ") },
            secrets = listOfNotNull(active?.address, active?.linkServer?.address),
        )
        platform.copyToClipboard(text)
        platform.toast(copied)
        platform.openUri(SamLinks.SUPPORT)
    }
}

/** «معرفی به دوستان»: Android share sheet with a short Persian message and the channel link. */
@Composable
internal fun ShareAppRow() {
    val platform = LocalPlatform.current
    SettingsMenuRow(
        title = stringResource(Res.string.sam_share_title),
        subtitle = stringResource(Res.string.sam_share_sub),
        art = SettingsArts.Share,
    ) { platform.shareText(SamReport.SHARE_TEXT) }
}

object SamReport {
    const val SHARE_TEXT =
        "من از «سام وی‌پی‌ان» استفاده می‌کنم؛ سریع، پایدار و با پشتیبانی فارسی 🚀\n" +
            "برای دانلود برنامه و خرید اشتراک به کانال ما سر بزنید:\n" +
            "https://t.me/SAMVPN20"

    private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val url = Regex("[a-zA-Z][a-zA-Z0-9+.-]*://\\S+")
    private val ipv4 = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?\\b")
    private val ipv6 = Regex("\\[?\\b(?:[0-9a-fA-F]{1,4}:){2,7}[0-9a-fA-F]{0,4}\\b\\]?(?::\\d+)?")
    private val longToken = Regex("\\b[A-Za-z0-9_\\-+/=]{32,}\\b")

    /** Removes anything that could identify the server or the account: addresses, UUIDs, links, keys. */
    fun redact(text: String, secrets: List<String> = emptyList()): String {
        var out = text
        secrets.filter { it.length >= 4 }.forEach { out = out.replace(it, "<server>", ignoreCase = true) }
        out = url.replace(out, "<link>")
        out = uuid.replace(out, "<id>")
        out = ipv4.replace(out, "<ip>")
        out = ipv6.replace(out, "<ip>")
        out = longToken.replace(out, "<key>")
        return out
    }

    fun lastError(): String? {
        val status = VpnManager.status.value.error?.takeIf { it.isNotBlank() }
        val logged = runCatching {
            LogBus.entries.value.lastOrNull { it.level == 'E' }?.text?.takeIf { it.isNotBlank() }
        }.getOrNull()
        return status ?: logged
    }

    fun build(platform: Platform, serverName: String?, protocol: String?, secrets: List<String>): String {
        val state = VpnManager.status.value.state.name
        val now = currentTimeMillis()
        val (y, m, d) = SamUsage.gregorian(now.floorDiv(86_400_000L))
        val minutes = (now % 86_400_000L) / 60_000L
        val time = "$y-${m.pad()}-${d.pad()} ${(minutes / 60).toInt().pad()}:${(minutes % 60).toInt().pad()} UTC"
        val error = lastError()?.let { redact(it, secrets).take(600) } ?: "—"
        return buildString {
            appendLine("گزارش مشکل SamVPN")
            appendLine("App: SamVPN ${AppInfo.versionName} (${AppInfo.versionCode})")
            appendLine("Device: ${platform.deviceSummary.ifBlank { "—" }}")
            appendLine("Server: ${serverName?.let { redact(it, secrets) }?.ifBlank { null } ?: "—"}")
            appendLine("Protocol: ${protocol?.ifBlank { null } ?: "—"}")
            appendLine("Status: $state")
            appendLine("Last error: $error")
            appendLine("Time: $time")
            appendLine()
            append("توضیح مشکل: ")
        }
    }

    private fun Int.pad(): String = toString().padStart(2, '0')
}

// ---------------------------------------------------------------- «آمار مصرف»

@Composable
internal fun samPaletteForTools(): SamPalette = when {
    dev.cluvex.zedsecure.ui.noir.Noir.active -> SamStyles.noirPalette()
    dev.cluvex.zedsecure.ui.glass.Glass.active -> SamStyles.glassPalette()
    dev.cluvex.zedsecure.ui.bento.Bento.active -> SamStyles.bentoPalette()
    else -> SamStyles.materialPalette()
}

@Composable
private fun samTypes(): SamTypes =
    if (dev.cluvex.zedsecure.ui.noir.Noir.active) SamStyles.noirTypes() else SamStyles.materialTypes()

@Composable
internal fun UsagePage(contentPadding: PaddingValues, modifier: Modifier) {
    val platform = LocalPlatform.current
    var tick by remember { mutableIntStateOf(0) }
    var range by remember { mutableIntStateOf(7) }
    var confirmReset by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            tick++
        }
    }
    val raw = remember(tick) { platform.samPref(SamUsage.KEY) }
    val days = remember(raw) { SamUsage.parse(raw) }
    val today = SamUsage.epochDay(currentTimeMillis(), platform.utcOffsetMillis)
    val window = SamUsage.window(days, today, range)
    val todayDay = days[today] ?: SamUsage.Day(today, 0, 0)
    val p = samPaletteForTools()
    val t = samTypes()

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            text = { dev.cluvex.zedsecure.ui.tv.TvFocusHost { Text(stringResource(Res.string.sam_usage_reset_confirm)) } },
            confirmButton = { dev.cluvex.zedsecure.ui.tv.TvFocusHost {
                TextButton(onClick = {
                    platform.setSamPref(SamUsage.KEY, null)
                    confirmReset = false
                    tick++
                }) { Text(stringResource(Res.string.sam_usage_reset_yes)) }
            } },
            dismissButton = { dev.cluvex.zedsecure.ui.tv.TvFocusHost { TextButton(onClick = { confirmReset = false }) { Text(stringResource(Res.string.sam_usage_cancel)) } } },
        )
    }

    SettingsPageScaffold(
        title = stringResource(Res.string.sam_usage_title),
        subtitle = stringResource(Res.string.sam_usage_subtitle),
        art = SettingsArts.Usage,
        contentPadding = contentPadding,
        modifier = modifier,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
                .clip(RoundedCornerShape(22.dp)).background(p.raised).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(Res.string.sam_usage_today), style = t.caption, color = p.text2)
            Text(ltrIsolate(SamSubs.bytes(todayDay.total)), style = t.title, color = p.text)
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                UsageLegend(stringResource(Res.string.sam_usage_down), SamSubs.bytes(todayDay.down), p.accent, p, t)
                UsageLegend(stringResource(Res.string.sam_usage_up), SamSubs.bytes(todayDay.up), p.accent.copy(alpha = 0.45f), p, t)
            }
        }

        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
                .clip(RoundedCornerShape(22.dp)).background(p.raised).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.sam_usage_period, range.toString()), style = t.caption, color = p.text2)
                    Text(ltrIsolate(SamSubs.bytes(window.sumOf { it.total })), style = t.stat, color = p.text)
                }
                RangeChip(stringResource(Res.string.sam_usage_7), range == 7, p, t) { range = 7 }
                Spacer(Modifier.width(6.dp))
                RangeChip(stringResource(Res.string.sam_usage_30), range == 30, p, t) { range = 30 }
            }
            UsageBars(window, p, t)
            if (days.isEmpty()) Text(stringResource(Res.string.sam_usage_empty), style = t.body, color = p.text2)
        }

        Text(
            stringResource(Res.string.sam_usage_note),
            style = t.caption,
            color = p.text2,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
        )
        SettingsGroup {
            SettingsMenuRow(
                title = stringResource(Res.string.sam_usage_reset),
                art = SettingsArts.Usage,
            ) { confirmReset = true }
        }
    }
}

@Composable
private fun UsageLegend(label: String, value: String, color: androidx.compose.ui.graphics.Color, p: SamPalette, t: SamTypes) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(color))
        Text("$label ${ltrIsolate(value)}", style = t.body, color = p.text2)
    }
}

@Composable
private fun RangeChip(label: String, selected: Boolean, p: SamPalette, t: SamTypes, onClick: () -> Unit) {
    Text(
        label,
        style = t.caption.copy(fontWeight = FontWeight.SemiBold),
        color = if (selected) p.onAccent else p.text2,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) p.accent else p.sheet)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun UsageBars(window: List<SamUsage.Day>, p: SamPalette, t: SamTypes) {
    val max = (window.maxOfOrNull { it.total } ?: 0L).coerceAtLeast(1L)
    val labelEvery = if (window.size <= 7) 1 else 5
    Column(Modifier.animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().height(150.dp),
            horizontalArrangement = Arrangement.spacedBy(if (window.size <= 7) 10.dp else 3.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            window.forEach { day ->
                val frac = (day.total.toFloat() / max).coerceIn(0f, 1f)
                val upFrac = if (day.total > 0) day.up.toFloat() / day.total else 0f
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom) {
                    if (day.total > 0) {
                        Column(
                            Modifier.fillMaxWidth().fillMaxHeight(frac.coerceAtLeast(0.02f))
                                .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp)),
                        ) {
                            Box(Modifier.fillMaxWidth().weight(upFrac.coerceAtLeast(0.0001f)).background(p.accent.copy(alpha = 0.45f)))
                            Box(Modifier.fillMaxWidth().weight((1f - upFrac).coerceAtLeast(0.0001f)).background(p.accent))
                        }
                    } else {
                        Box(Modifier.fillMaxWidth().height(2.dp).background(p.text2.copy(alpha = 0.25f)))
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (window.size <= 7) 10.dp else 3.dp)) {
            window.forEachIndexed { i, day ->
                val (_, jm, jd) = SamUsage.jalali(day.day)
                val show = (window.size - 1 - i) % labelEvery == 0
                Text(
                    if (show) "$jm/$jd" else "",
                    style = t.caption.copy(fontSize = if (window.size <= 7) 11.sp else 9.sp),
                    color = p.text2,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

// ---------------------------------------------------------------- «سوالات متداول»

private val FAQ = listOf(
    "برنامه نصب نمی‌شود یا Play Protect هشدار می‌دهد" to
        "چون برنامه از Play Store نصب نمی‌شود، Google Play Protect ممکن است هشدار بدهد. روی «جزئیات بیشتر» بزنید و «نصب در هر صورت» را انتخاب کنید. اگر پیام «بسته نامعتبر است» دیدید، فایل را دوباره و کامل دانلود کنید؛ برای بیشتر گوشی‌ها نسخهٔ arm64-v8a مناسب است و اگر نصب نشد نسخهٔ universal را امتحان کنید.",
    "لینک اشتراک را چطور اضافه کنم؟" to
        "لینک اشتراکی را که بعد از خرید از ربات @sam9396bot گرفته‌اید کپی کنید. در برنامه به صفحهٔ سرورها بروید، دکمهٔ + را بزنید و «چسباندن لینک اشتراک» را انتخاب کنید. سرورها خودکار اضافه می‌شوند و حجم و روزهای باقی‌مانده بالای صفحهٔ اصلی نمایش داده می‌شود.",
    "وصل نمی‌شود یا سرعت کم است" to
        "اول اینترنت گوشی را بدون VPN بررسی کنید. بعد از صفحهٔ سرورها یک سرور دیگر انتخاب کنید یا با «تست پینگ» سرور سالم‌تر را پیدا کنید. اگر همهٔ سرورها خطا دادند، اشتراک را به‌روز کنید و دوباره وصل شوید. اگر باز هم مشکل داشتید از «امنیت و ابزارها › گزارش مشکل» گزارش را برای پشتیبانی بفرستید.",
    "اشتراک را چطور به‌روز کنم؟" to
        "در صفحهٔ سرورها روی اشتراک خود بزنید و «به‌روزرسانی» را انتخاب کنید (یا صفحه را به پایین بکشید). این کار سرورهای جدید و حجم باقی‌مانده را از سرور می‌گیرد. اگر سرورها عوض شده‌اند حتماً یک بار به‌روزرسانی کنید.",
    "تمدید اشتراک" to
        "برای تمدید یا خرید حجم بیشتر به ربات https://t.me/sam9396bot بروید. روی نشان اشتراک در صفحهٔ اصلی هم دکمهٔ «تمدید اشتراک» هست. بعد از تمدید، اشتراک را در برنامه به‌روز کنید.",
    "گاردین چیست؟" to
        "گاردین در «تنظیمات › امنیت و ابزارها» تبلیغات، بدافزار، فیشینگ و دسته‌هایی مثل محتوای بزرگسالان یا شبکه‌های اجتماعی را مسدود می‌کند. هر دسته را که روشن یا خاموش کنید، اتصال یک بار خودکار از نو برقرار می‌شود تا قانون جدید فوراً اعمال شود.",
    "قطع شدن VPN در پس‌زمینه (بهینه‌سازی باتری)" to
        "اگر VPN بعد از مدتی خودبه‌خود قطع می‌شود، بهینه‌سازی باتری را برای سام وی‌پی‌ان خاموش کنید: تنظیمات گوشی › برنامه‌ها › سام وی‌پی‌ان › باتری › «بدون محدودیت». در گوشی‌های شیائومی، سامسونگ و هوآوی «اجرای خودکار» را هم روشن کنید.",
    "VPN همیشه روشن (Always-on)" to
        "در تنظیمات گوشی › شبکه و اینترنت › VPN، کنار سام وی‌پی‌ان روی چرخ‌دنده بزنید و «VPN همیشه روشن» را فعال کنید تا بعد از روشن شدن گوشی یا قطع شبکه خودکار وصل شود. گزینهٔ «مسدود کردن اتصال‌های بدون VPN» را فقط وقتی روشن کنید که می‌خواهید بدون VPN هیچ اینترنتی نداشته باشید.",
)

@Composable
internal fun FaqPage(contentPadding: PaddingValues, modifier: Modifier) {
    val platform = LocalPlatform.current
    val p = samPaletteForTools()
    val t = samTypes()
    var open by remember { mutableIntStateOf(-1) }
    SettingsPageScaffold(
        title = stringResource(Res.string.sam_faq_title),
        subtitle = stringResource(Res.string.sam_faq_subtitle),
        art = SettingsArts.Faq,
        contentPadding = contentPadding,
        modifier = modifier,
    ) {
        FAQ.forEachIndexed { i, (q, a) ->
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp)).background(p.raised)
                    .clickable { open = if (open == i) -1 else i }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(q, style = t.label, color = p.text, modifier = Modifier.weight(1f))
                    Text(if (open == i) "−" else "+", style = t.stat, color = p.accent)
                }
                if (open == i) Text(a, style = t.body, color = p.text2)
            }
        }
        SettingsGroup {
            SettingsMenuRow(
                title = "پشتیبانی",
                subtitle = "@amirsam1819",
                art = SettingsArts.Telegram,
            ) { platform.openUri(SamLinks.SUPPORT) }
        }
    }
}


/** «ارسال به تلویزیون» hub: phone side (send) and TV side (receive). */
@Composable
internal fun TvHubPage(contentPadding: androidx.compose.foundation.layout.PaddingValues, modifier: androidx.compose.ui.Modifier, onOpen: (SettingsPage) -> Unit) {
    SettingsPageScaffold(
        title = tvTransferTitle(),
        subtitle = "انتقال اشتراک و سرورها بین گوشی و تلویزیون",
        art = SettingsArts.Tv,
        contentPadding = contentPadding,
        modifier = modifier,
    ) {
        SettingsGroup(tvTransferTitle()) {
            SettingsMenuRow(
                title = tvTransferTitle(),
                subtitle = "روی گوشی: QR تلویزیون را اسکن کنید و اشتراک را بفرستید",
                art = SettingsArts.Tv,
            ) { onOpen(SettingsPage.TvSend) }
            SettingsMenuRow(
                title = "دریافت از گوشی",
                subtitle = "روی تلویزیون: نمایش QR برای دریافت از گوشی",
                art = SettingsArts.Tv,
            ) { onOpen(SettingsPage.TvReceive) }
        }
    }
}


/**
 * Label of the TV hand-off entry. A phone sends to the TV («ارسال به تلویزیون»); on the TV itself the same
 * entry must read «ارسال به گوشی» (user report: the TV showed "Send to TV").
 */
@androidx.compose.runtime.Composable
internal fun tvTransferTitle(): String =
    if (dev.cluvex.zedsecure.ui.platform.LocalPlatform.current.isTv) TV_TRANSFER_TITLE_TV else TV_TRANSFER_TITLE_PHONE

internal const val TV_TRANSFER_TITLE_PHONE = "ارسال به تلویزیون"
internal const val TV_TRANSFER_TITLE_TV = "ارسال به گوشی"

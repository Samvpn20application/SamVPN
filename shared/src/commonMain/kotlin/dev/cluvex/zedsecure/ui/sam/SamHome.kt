@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.cluvex.zedsecure.ui.sam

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cluvex.zedsecure.domain.config.Subscription
import dev.cluvex.zedsecure.platform.AppInfo
import dev.cluvex.zedsecure.platform.currentTimeMillis
import dev.cluvex.zedsecure.platform.fmtLatin
import dev.cluvex.zedsecure.platform.httpJson
import dev.cluvex.zedsecure.shared.resources.*
import dev.cluvex.zedsecure.ui.format.ltrIsolate
import dev.cluvex.zedsecure.ui.noir.Noir
import dev.cluvex.zedsecure.ui.noir.NoirBadge
import dev.cluvex.zedsecure.ui.noir.NoirButton
import dev.cluvex.zedsecure.ui.noir.NoirButtonKind
import dev.cluvex.zedsecure.ui.noir.NoirSheet
import dev.cluvex.zedsecure.ui.noir.NoirType
import dev.cluvex.zedsecure.ui.platform.LocalPlatform
import dev.cluvex.zedsecure.ui.platform.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.stringResource

object SamMemPrefs {
    val map: MutableMap<String, String> = mutableMapOf()
}

object SamLinks {
    const val RENEW = "https://t.me/sam9396bot"
    const val SUPPORT = "https://t.me/sam9396bot"
    const val CHANNEL = "https://t.me/SAMVPN20"

    // TEST build reads announcements from SamVPN-Test. The final 1.0.1 must switch this to "Samvpn20application/SamVPN".
    const val ANNOUNCE_REPO = "Samvpn20application/SamVPN-Test"
    const val ANNOUNCE_API = "https://api.github.com/repos/$ANNOUNCE_REPO/contents/announcement.json?ref=main"
    const val ANNOUNCE_RAW = "https://raw.githubusercontent.com/$ANNOUNCE_REPO/main/announcement.json"
}

data class SamPlan(
    val daysLeft: Int?,
    val expired: Boolean,
    val remainingBytes: Long?,
    val totalBytes: Long?,
    val fractionLeft: Float?,
) {
    val lowDays: Boolean get() = expired || (daysLeft != null && daysLeft <= 3)
    val lowTraffic: Boolean get() = fractionLeft != null && fractionLeft < 0.10f
    val warn: Boolean get() = lowDays || lowTraffic
    val critical: Boolean get() = expired || (daysLeft != null && daysLeft <= 1) || (remainingBytes != null && remainingBytes <= 0L)
}

object SamSubs {
    /** The subscription to show: the active profile's, otherwise the first one that reports usage or expiry. */
    fun pick(active: Subscription?, all: List<Subscription>): Subscription? =
        active?.takeIf { it.hasInfo() } ?: all.firstOrNull { it.enabled && it.hasInfo() } ?: active

    fun Subscription.hasInfo(): Boolean = total != null || expireAt != null || used != null

    fun plan(sub: Subscription, now: Long = currentTimeMillis()): SamPlan {
        val exp = sub.expireAt?.takeIf { it > 0 }
        val expired = exp != null && exp <= now
        val daysLeft = exp?.let { if (it <= now) 0 else ((it - now + 86_399_999L) / 86_400_000L).toInt() }
        val total = sub.total?.takeIf { it > 0 }
        val used = sub.used
        val remaining = if (total != null) (total - (used ?: 0L)).coerceAtLeast(0L) else null
        val fraction = if (total != null && remaining != null) (remaining.toDouble() / total).toFloat().coerceIn(0f, 1f) else null
        return SamPlan(daysLeft, expired, remaining, total, fraction)
    }

    fun bytes(v: Long): String = when {
        v < 1_024L -> "$v B"
        v < 1_048_576L -> "%.0f KB".fmtLatin(v / 1024.0)
        v < 1_073_741_824L -> "%.0f MB".fmtLatin(v / 1_048_576.0)
        else -> "%.2f GB".fmtLatin(v / 1_073_741_824.0)
    }
}

/** Posts the expiry / low-traffic notification at most once a day. */
object SamAlerts {
    private const val KEY_DAY = "sam_alert_day"

    fun check(platform: Platform, sub: Subscription?, title: String, bodyFor: (SamPlan) -> String) {
        sub ?: return
        val plan = SamSubs.plan(sub)
        if (!plan.warn) return
        val day = (currentTimeMillis() / 86_400_000L).toString()
        if (platform.samPref(KEY_DAY) == day) return
        platform.setSamPref(KEY_DAY, day)
        platform.postAlert(title, bodyFor(plan))
    }
}

data class SamAnnouncement(
    val id: String,
    val title: String,
    val message: String,
    val link: String?,
    val enabled: Boolean,
)

object SamAnnouncements {
    private const val KEY_DISMISSED = "sam_announce_dismissed"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun fetch(): SamAnnouncement? = withContext(Dispatchers.Default) {
        val headers = mapOf("User-Agent" to AppInfo.userAgent, "Accept" to "application/vnd.github.raw")
        val body = runCatching {
            httpJson("GET", SamLinks.ANNOUNCE_API, headers, null, 10_000, 12_000).takeIf { it.code in 200..299 }?.body
        }.getOrNull() ?: runCatching {
            httpJson("GET", SamLinks.ANNOUNCE_RAW + "?t=" + currentTimeMillis() / 60_000L, mapOf("User-Agent" to AppInfo.userAgent), null, 10_000, 12_000)
                .takeIf { it.code in 200..299 }?.body
        }.getOrNull() ?: return@withContext null
        parse(body)
    }

    fun parse(body: String): SamAnnouncement? = runCatching {
        val o: JsonObject = json.parseToJsonElement(body.trim()).jsonObject
        fun str(k: String) = o[k]?.jsonPrimitive?.contentOrNull?.trim()
        SamAnnouncement(
            id = str("id").orEmpty(),
            title = str("title").orEmpty(),
            message = str("message").orEmpty(),
            link = str("link")?.takeIf { it.startsWith("https://") || it.startsWith("http://") || it.startsWith("tg://") },
            enabled = o["enabled"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }.getOrNull()?.takeIf { it.enabled && it.id.isNotBlank() && (it.title.isNotBlank() || it.message.isNotBlank()) }

    fun isDismissed(platform: Platform, a: SamAnnouncement) = platform.samPref(KEY_DISMISSED) == a.id

    fun dismiss(platform: Platform, a: SamAnnouncement) = platform.setSamPref(KEY_DISMISSED, a.id)
}

/** Runs the daily expiry check and fetches the announcement; shows it once as a dialog. Works in every design. */
@Composable
fun SamHomeEffects(sub: Subscription?, connected: Boolean) {
    val platform = LocalPlatform.current
    val warnTitle = stringResource(Res.string.sam_warn_title)
    val expiredText = stringResource(Res.string.sam_warn_expired)
    val daysTemplate = stringResource(Res.string.sam_warn_days, "\u0000")
    val trafficTemplate = stringResource(Res.string.sam_warn_traffic, "\u0000")
    LaunchedEffect(sub?.id, sub?.lastUpdated, sub?.expireAt, sub?.total, sub?.used) {
        SamAlerts.check(platform, sub, warnTitle) { plan ->
            val parts = mutableListOf<String>()
            if (plan.expired) parts += expiredText
            else if (plan.lowDays) parts += daysTemplate.replace("\u0000", (plan.daysLeft ?: 0).toString())
            if (plan.lowTraffic) parts += trafficTemplate.replace("\u0000", SamSubs.bytes(plan.remainingBytes ?: 0L))
            parts.joinToString("\n")
        }
    }
    var announcement by remember { mutableStateOf<SamAnnouncement?>(null) }
    LaunchedEffect(connected) {
        val a = SamAnnouncements.fetch()
        if (a != null && !SamAnnouncements.isDismissed(platform, a)) announcement = a
    }
    val a = announcement
    if (a != null) {
        val close = {
            SamAnnouncements.dismiss(platform, a)
            announcement = null
        }
        AlertDialog(
            onDismissRequest = close,
            title = if (a.title.isNotBlank()) ({ Text(a.title, fontWeight = FontWeight.Bold) }) else null,
            text = if (a.message.isNotBlank()) ({ Text(a.message) }) else null,
            confirmButton = {
                if (a.link != null) {
                    TextButton(onClick = {
                        platform.openUri(a.link)
                        close()
                    }) { Text(stringResource(Res.string.sam_announce_open)) }
                } else {
                    TextButton(onClick = close) { Text(stringResource(Res.string.sam_announce_close)) }
                }
            },
            dismissButton = if (a.link != null) ({ TextButton(onClick = close) { Text(stringResource(Res.string.sam_announce_close)) } }) else null,
        )
    }
}

/** Colors the subscription chip and its sheet take from the design they sit in. */
@Immutable
data class SamPalette(
    val sheet: Color,
    val raised: Color,
    val text: Color,
    val text2: Color,
    val good: Color,
    val warn: Color,
    val bad: Color,
    val bar: Color,
    val accent: Color,
    val onAccent: Color,
    val scrim: Color = Color.Black.copy(alpha = 0.45f),
)

/** Text styles the chip and sheet use, so each design keeps its own typeface. */
@Immutable
data class SamTypes(
    val chip: TextStyle,
    val title: TextStyle,
    val label: TextStyle,
    val body: TextStyle,
    val caption: TextStyle,
    val stat: TextStyle,
    val button: TextStyle,
)

object SamStyles {
    @Composable
    fun noirPalette(): SamPalette {
        val c = Noir.colors
        return SamPalette(c.sheet, c.raised2, c.text, c.text2, c.good, c.warn, c.bad, c.chalk, c.accent, c.onAccent, c.scrim)
    }

    @Composable
    fun noirTypes() = SamTypes(
        chip = NoirType.label(13.sp, FontWeight.SemiBold),
        title = NoirType.title(24.sp),
        label = NoirType.label(15.sp, FontWeight.SemiBold),
        body = NoirType.body(13.5.sp),
        caption = NoirType.caption(12.sp),
        stat = NoirType.label(16.sp, FontWeight.Bold),
        button = NoirType.label(15.sp, FontWeight.SemiBold),
    )

    @Composable
    fun bentoPalette(): SamPalette {
        val c = dev.cluvex.zedsecure.ui.bento.Bento.colors
        return SamPalette(
            sheet = c.surface,
            raised = c.surface2,
            text = c.ink,
            text2 = c.muted,
            good = c.good,
            warn = c.mid,
            bad = if (c.dark) c.danger else c.bad,
            bar = c.lime,
            accent = c.lime,
            onAccent = c.onLime,
        )
    }

    @Composable
    fun glassPalette(): SamPalette {
        val c = dev.cluvex.zedsecure.ui.glass.Glass.colors
        return SamPalette(
            sheet = c.sheet,
            raised = c.fill2,
            text = c.label,
            text2 = c.label2,
            good = c.green,
            warn = c.orange,
            bad = c.red,
            bar = c.tint,
            accent = c.tint,
            onAccent = Color.White,
            scrim = c.dim,
        )
    }

    /** Material 3 look used by the Pixel and classic home designs. */
    @Composable
    fun materialPalette(): SamPalette {
        val cs = MaterialTheme.colorScheme
        return SamPalette(
            sheet = cs.surfaceContainerLow,
            raised = cs.surfaceContainerHighest,
            text = cs.onSurface,
            text2 = cs.onSurfaceVariant,
            good = Color(0xFF34A853),
            warn = Color(0xFFE8A317),
            bad = cs.error,
            bar = cs.primary,
            accent = cs.primary,
            onAccent = cs.onPrimary,
            scrim = cs.scrim.copy(alpha = 0.32f),
        )
    }

    @Composable
    fun materialTypes(): SamTypes {
        val t = MaterialTheme.typography
        return SamTypes(
            chip = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            title = t.headlineSmall.copy(fontWeight = FontWeight.Bold),
            label = t.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            body = t.bodyMedium,
            caption = t.labelMedium,
            stat = t.titleMedium.copy(fontWeight = FontWeight.Bold),
            button = t.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
        )
    }
}

/** True when the chip has something to show for this subscription. */
fun samChipShown(sub: Subscription?): Boolean = sub != null && with(SamSubs) { sub.hasInfo() }

/** Compact chip text («23 روز · 45 GB»), or null when there is nothing to show. */
@Composable
private fun samChipLabel(sub: Subscription, plan: SamPlan): String? {
    val days = when {
        plan.expired -> stringResource(Res.string.sam_expired)
        plan.daysLeft == null -> null
        else -> stringResource(Res.string.sam_days_value, ltrIsolate(plan.daysLeft.toString()))
    }
    val traffic = plan.remainingBytes?.let { ltrIsolate(SamSubs.bytes(it)) }
        ?: if (sub.total == null && sub.used != null) stringResource(Res.string.sam_unlimited) else null
    return listOfNotNull(days, traffic).joinToString("  ·  ").takeIf { it.isNotBlank() }
}

/** Noir home: one compact chip («23 days · 45 GB»); tap opens a sheet with details and renew / support / channel. Hidden without subscription info. */
@Composable
fun SamNoirChip(sub: Subscription?, modifier: Modifier = Modifier) {
    SamPlanChip(sub, SamStyles.noirPalette(), SamStyles.noirTypes(), modifier, sheet = { s, plan, dismiss ->
        NoirSheet(onDismiss = dismiss, title = stringResource(Res.string.sam_plan_title)) {
            SamPlanBody(s, plan, SamStyles.noirPalette(), SamStyles.noirTypes()) { text, primary, h, onClick, m ->
                NoirButton(
                    text = text,
                    onClick = onClick,
                    kind = if (primary) NoirButtonKind.Accent else NoirButtonKind.Secondary,
                    height = h,
                    modifier = m,
                )
            }
        }
    })
}

/**
 * The same chip and sheet for every other home design (Bento, Glass, Pixel, classic):
 * colors and text styles come from the design, the content and links are shared.
 */
@Composable
fun SamPlanChip(
    sub: Subscription?,
    palette: SamPalette,
    types: SamTypes,
    modifier: Modifier = Modifier,
    sheet: (@Composable (Subscription, SamPlan, () -> Unit) -> Unit)? = null,
) {
    if (sub == null || !samChipShown(sub)) return
    val plan = SamSubs.plan(sub)
    var open by remember { mutableStateOf(false) }
    val tone = when {
        plan.critical -> palette.bad
        plan.warn -> palette.warn
        else -> palette.text2
    }
    val label = samChipLabel(sub, plan) ?: return
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (plan.warn) tone.copy(alpha = 0.14f) else palette.raised)
            .clickable { open = true }
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(if (plan.warn) tone else palette.good))
        Text(label, style = types.chip, color = if (plan.warn) tone else palette.text, maxLines = 1)
    }
    if (open) {
        val dismiss = { open = false }
        if (sheet != null) sheet(sub, plan, dismiss) else SamGenericSheet(sub, plan, palette, types, dismiss)
    }
}

@Composable
private fun SamGenericSheet(sub: Subscription, plan: SamPlan, palette: SamPalette, types: SamTypes, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = palette.sheet,
        contentColor = palette.text,
        scrimColor = palette.scrim,
        dragHandle = {
            Box(
                Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50)).background(palette.text2.copy(alpha = 0.35f)),
            )
        },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 18.dp)) {
            Text(
                stringResource(Res.string.sam_plan_title),
                style = types.title,
                color = palette.text,
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 4.dp, bottom = 12.dp),
            )
            SamPlanBody(sub, plan, palette, types) { text, primary, h, onClick, m ->
                Box(
                    m.height(h).clip(RoundedCornerShape(50))
                        .background(if (primary) palette.accent else palette.raised)
                        .clickable(onClick = onClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text,
                        style = types.button,
                        color = if (primary) palette.onAccent else palette.text,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Sheet content shared by all designs: days / traffic left, used of total, bar, warning, renew / support / channel. */
@Composable
private fun SamPlanBody(
    sub: Subscription,
    plan: SamPlan,
    palette: SamPalette,
    types: SamTypes,
    button: @Composable (text: String, primary: Boolean, height: Dp, onClick: () -> Unit, modifier: Modifier) -> Unit,
) {
    val c = palette
    val platform = LocalPlatform.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val name = sub.title?.takeIf { it.isNotBlank() } ?: sub.name
        if (name.isNotBlank()) {
            Text(name, style = types.label, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            SamStat(
                label = stringResource(Res.string.sam_days_label),
                value = when {
                    plan.expired -> stringResource(Res.string.sam_expired)
                    plan.daysLeft == null -> stringResource(Res.string.sam_no_expiry)
                    else -> stringResource(Res.string.sam_days_value, ltrIsolate(plan.daysLeft.toString()))
                },
                alert = plan.lowDays,
                palette = c,
                types = types,
                modifier = Modifier.weight(1f),
            )
            SamStat(
                label = stringResource(Res.string.sam_traffic_label),
                value = plan.remainingBytes?.let { ltrIsolate(SamSubs.bytes(it)) } ?: stringResource(Res.string.sam_unlimited),
                alert = plan.lowTraffic,
                palette = c,
                types = types,
                modifier = Modifier.weight(1f),
            )
        }
        val used = sub.used
        if (used != null) {
            Text(
                stringResource(
                    Res.string.sam_used_of,
                    ltrIsolate(SamSubs.bytes(used)),
                    plan.totalBytes?.let { ltrIsolate(SamSubs.bytes(it)) } ?: stringResource(Res.string.sam_unlimited),
                ),
                style = types.body,
                color = c.text2,
            )
        }
        val frac = plan.fractionLeft
        if (frac != null) {
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.raised)) {
                Box(
                    Modifier.fillMaxWidth(frac.coerceAtLeast(0.02f)).fillMaxHeight()
                        .clip(RoundedCornerShape(3.dp)).background(if (plan.critical) c.bad else if (plan.lowTraffic) c.warn else c.bar),
                )
            }
        }
        if (plan.warn) {
            Text(
                stringResource(if (plan.expired) Res.string.sam_warn_expired else Res.string.sam_warn_banner),
                style = types.body,
                color = if (plan.critical) c.bad else c.warn,
            )
        }
        Spacer(Modifier.height(4.dp))
        button(stringResource(Res.string.sam_renew), true, 52.dp, { platform.openUri(SamLinks.RENEW) }, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            button(stringResource(Res.string.sam_support), false, 46.dp, { platform.openUri(SamLinks.SUPPORT) }, Modifier.weight(1f))
            button(stringResource(Res.string.sam_channel), false, 46.dp, { platform.openUri(SamLinks.CHANNEL) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SamStat(label: String, value: String, alert: Boolean, palette: SamPalette, types: SamTypes, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(palette.raised).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = types.caption, color = palette.text2, maxLines = 1)
        Text(
            value,
            style = types.stat,
            color = if (alert) palette.warn else palette.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.cluvex.zedsecure.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.cluvex.zedsecure.core.VpnManager
import dev.cluvex.zedsecure.domain.model.ConnectionState
import dev.cluvex.zedsecure.platform.AppInfo
import dev.cluvex.zedsecure.platform.currentTimeMillis
import dev.cluvex.zedsecure.platform.httpJson
import dev.cluvex.zedsecure.shared.resources.*
import dev.cluvex.zedsecure.shared.resources.Res
import dev.cluvex.zedsecure.ui.platform.rememberAppSheetState
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource

/**
 * «تست دسترسی سرویس‌ها»: GETs each service through the running tunnel's local SOCKS port.
 * Heuristics (conservative): 403/451 or a known region-block marker in the body = blocked;
 * Verdict per service table below; unclear answers = «نامشخص», no answer in 8 s = error.
 */
/**
 * One row per service: [url] is an endpoint that reveals a region block, [block] extra markers searched in
 * body + final URL + Location, [ok] markers that prove a real (non-blocked) answer — when set, an answer
 * without one is «نامشخص». [strict] = a plain 403 from this service means sanctioned.
 */
private data class Svc(
    val name: String,
    val url: String,
    val block: List<String> = emptyList(),
    val ok: List<String> = emptyList(),
    val strict: Boolean = false,
)

private val AI_SERVICES = listOf(
    Svc("ChatGPT", "https://api.openai.com/compliance/cookie_requirements",
        listOf("unsupported_country"), ok = listOf("cookie"), strict = true),
    Svc("OpenAI API", "https://api.openai.com/v1/models",
        listOf("unsupported_country_region_territory", "unsupported_country"),
        ok = listOf("api key", "invalid_request_error", "invalid_api_key"), strict = true),
    Svc("Gemini", "https://generativelanguage.googleapis.com/v1beta/models",
        listOf("user location is not supported", "not available in your country", "isn't supported in your country",
            "not supported in your country", "your client does not have permission"),
        ok = listOf("unregistered callers", "api key not valid", "api_key_invalid", "consumer_suspended", "permission_denied"), strict = true),
    Svc("Claude", "https://claude.ai/login", listOf("app-unavailable-in-region", "unavailable-in-region"), strict = true),
    Svc("Copilot", "https://copilot.microsoft.com/", listOf("isn't available in your", "not available in your", "copilot is not available"), strict = true),
    Svc("Grok", "https://grok.com/", listOf("not available in your", "unavailable in your", "restricted"), strict = true),
    Svc("Perplexity", "https://www.perplexity.ai/", listOf("not available in your", "unavailable in your"), strict = true),
    Svc("Docker Hub", "https://registry-1.docker.io/v2/", listOf("sanctioned", "restricted", "denied: "), ok = listOf("unauthorized"), strict = true),
    Svc("Spotify", "https://www.spotify.com/", listOf("not available in your country", "select-your-country", "not-available"), strict = true),
)

private val SOCIAL_SERVICES = listOf(
    Svc("Instagram", "https://www.instagram.com/"),
    Svc("Telegram", "https://web.telegram.org/"),
    Svc("WhatsApp", "https://web.whatsapp.com/"),
    Svc("YouTube", "https://www.youtube.com/"),
    Svc("X / Twitter", "https://x.com/"),
    Svc("TikTok", "https://www.tiktok.com/"),
)

private enum class Access { Ok, Blocked, Filtered, Unknown, Error }

private data class Probe(val access: Access, val ms: Long, val code: Int?)

private val BLOCK_MARKERS = listOf(
    "unsupported_country", "unsupported_region", "app-unavailable-in-region", "not available in your country",
    "not available in your region", "isn't available in your country", "not supported in your country",
    "unavailable in your region", "sanctioned country", "embargo", "restricted country", "region_not_supported",
    "isn't currently supported in your country", "user location is not supported",
)

private val FILTER_MARKERS = listOf("peyvandha", "10.10.34.34", "10.10.34.35", "10.10.34.36")
private val CHALLENGE_MARKERS = listOf("just a moment...", "cf-chl", "challenge-platform", "attention required")

private const val BROWSER_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

private suspend fun request(method: String, url: String, socks: Int?) = withTimeoutOrNull(10_000) {
    runCatching {
        httpJson(method, url, mapOf("User-Agent" to BROWSER_UA, "Accept-Language" to "en-US,en;q=0.8"), null, 8_000, 8_000, socks)
    }.getOrNull()
}

/** Pure verdict from one answer, so it can be unit tested. */
internal fun serviceVerdict(name: String, code: Int, body: String, finalUrl: String): String {
    val svc = (AI_SERVICES + SOCIAL_SERVICES).firstOrNull { it.name == name } ?: Svc(name, "")
    return verdict(svc, code, body, finalUrl).name
}

private fun verdict(svc: Svc, code: Int, rawBody: String, finalUrl: String): Access {
    val hay = (rawBody.take(300_000) + "\n" + finalUrl).lowercase()
    if (FILTER_MARKERS.any { it in hay }) return Access.Filtered
    if (code == 451 || (BLOCK_MARKERS + svc.block).any { it in hay }) return Access.Blocked
    if (svc.ok.isNotEmpty() && svc.ok.any { it in hay } && code in 200..499) return Access.Ok
    if (CHALLENGE_MARKERS.any { it in hay }) return Access.Unknown
    if (code == 403 && svc.strict) return Access.Blocked
    if (svc.ok.isNotEmpty()) return Access.Unknown
    return when (code) {
        in 200..399, 401 -> Access.Ok
        else -> Access.Unknown
    }
}

/**
 * GET (redirects followed) and judge body + final URL with [verdict]; no answer = error. Latency is a second,
 * light HEAD on the now-warm connection.
 */
private suspend fun probe(svc: Svc, socks: Int?): Probe {
    val r = request("GET", svc.url, socks) ?: return Probe(Access.Error, 0, null)
    val finalUrl = listOfNotNull(r.headers["x-final-url"], r.headers["location"]).joinToString(" ")
    val access = verdict(svc, r.code, r.body, finalUrl)
    val start = currentTimeMillis()
    val head = request("HEAD", svc.url, socks)
    val ms = if (head != null) currentTimeMillis() - start else 0
    return Probe(access, ms, r.code)
}

/** Row inside Settings that opens the service access test. */
@Composable
internal fun ServiceAccessEntryRow(onClick: () -> Unit) {
    SettingsMenuRow(
        title = stringResource(Res.string.svc_test_title),
        subtitle = stringResource(Res.string.svc_test_desc),
        art = SettingsArts.ServiceTest,
        onClick = onClick,
    )
}

@Composable
internal fun ServiceAccessSheet(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val results = remember { mutableStateMapOf<String, Probe>() }
    var running by remember { mutableStateOf(false) }
    var viaVpn by remember { mutableStateOf<Boolean?>(null) }
    val p = samPaletteForTools()
    val all = AI_SERVICES + SOCIAL_SERVICES

    fun start() {
        val connected = VpnManager.status.value.state == ConnectionState.Connected && VpnManager.activeSocksPort != null
        val socks = if (connected) VpnManager.activeSocksPort else null
        viaVpn = connected
        running = true
        results.clear()
        scope.launch {
            val gate = Semaphore(5)
            all.map { svc -> async { gate.withPermit { results[svc.name] = probe(svc, socks) } } }.awaitAll()
            running = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberAppSheetState(), containerColor = p.sheet) {
        dev.cluvex.zedsecure.ui.tv.TvFocusHost {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).navigationBarsPadding().padding(bottom = 16.dp),
        ) {
            Text(stringResource(Res.string.svc_test_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = p.text)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(Res.string.svc_test_desc), style = MaterialTheme.typography.bodySmall, color = p.text2)
            Spacer(Modifier.height(12.dp))
            // summary header
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.raised).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    val okN = results.values.count { it.access == Access.Ok }
                    val blockedN = results.values.count { it.access == Access.Blocked }
                    val errN = results.values.count { it.access == Access.Error }
                    Text(
                        when {
                            running -> stringResource(Res.string.svc_test_running) + " ${results.size}/${all.size}"
                            results.isEmpty() -> "برای شروع «شروع تست» را بزنید"
                            else -> "$okN باز · $blockedN تحریم · $errN خطا"
                        },
                        color = p.text, fontWeight = FontWeight.SemiBold,
                    )
                    viaVpn?.let {
                        Text(if (it) "از طریق سرور" else "بدون VPN", style = MaterialTheme.typography.labelMedium, color = p.text2)
                    }
                }
                Button(enabled = !running, onClick = { start() }) {
                    Text(if (results.isEmpty()) stringResource(Res.string.svc_test_start) else "تست دوباره")
                }
            }
            Spacer(Modifier.height(12.dp))
            Group("هوش مصنوعی و ابزارها", AI_SERVICES, results, running, p)
            Spacer(Modifier.height(12.dp))
            Group("شبکه‌های اجتماعی", SOCIAL_SERVICES, results, running, p)
        }
    }
}
}

@Composable
private fun Group(title: String, list: List<Svc>, results: Map<String, Probe>, running: Boolean, p: dev.cluvex.zedsecure.ui.sam.SamPalette) {
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = p.text2, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.raised).padding(vertical = 4.dp)) {
        list.forEach { svc ->
            val r = results[svc.name]
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(p.accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    Text(svc.name.take(1), color = p.accent, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
                Text(svc.name, color = p.text, modifier = Modifier.weight(1f), maxLines = 1)
                if (r != null && r.access == Access.Ok && r.ms > 0) {
                    Text("${r.ms} ms", style = MaterialTheme.typography.labelMedium, color = p.text2,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(p.sheet).padding(horizontal = 8.dp, vertical = 3.dp))
                    Spacer(Modifier.width(6.dp))
                }
                val (label, color) = when (r?.access) {
                    null -> (if (running) "…" else "—") to p.text2
                    Access.Ok -> "باز می‌شود" to Color(0xFF34A853)
                    Access.Blocked -> "تحریم‌شده" to Color(0xFFE8A317)
                    Access.Filtered -> "فیلتر" to Color(0xFFE5484D)
                    Access.Unknown -> "نامشخص" to Color(0xFF9AA0A6)
                    Access.Error -> "خطا" to Color(0xFFE5484D)
                }
                Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = color,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 4.dp))
            }
        }
    }
}

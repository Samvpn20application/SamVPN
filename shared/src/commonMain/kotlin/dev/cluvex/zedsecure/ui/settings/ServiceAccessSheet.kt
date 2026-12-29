@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.cluvex.zedsecure.ui.settings

import androidx.compose.foundation.clickable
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
 * 2xx/3xx/401 = opens; anything else or no answer in 8 s = error.
 */
private data class Svc(val name: String, val url: String)

private val AI_SERVICES = listOf(
    Svc("ChatGPT", "https://chatgpt.com/"),
    Svc("OpenAI API", "https://api.openai.com/v1/models"),
    Svc("Gemini", "https://gemini.google.com/app"),
    Svc("Claude", "https://claude.ai/login"),
    Svc("Copilot", "https://copilot.microsoft.com/"),
    Svc("Grok", "https://grok.com/"),
    Svc("Perplexity", "https://www.perplexity.ai/"),
    Svc("Docker Hub", "https://hub.docker.com/"),
    Svc("Spotify", "https://open.spotify.com/"),
)

private val SOCIAL_SERVICES = listOf(
    Svc("Instagram", "https://www.instagram.com/"),
    Svc("Telegram", "https://web.telegram.org/"),
    Svc("WhatsApp", "https://web.whatsapp.com/"),
    Svc("YouTube", "https://www.youtube.com/"),
    Svc("X / Twitter", "https://x.com/"),
    Svc("TikTok", "https://www.tiktok.com/"),
)

private enum class Access { Ok, Blocked, Error }

private data class Probe(val access: Access, val ms: Long, val code: Int?)

private val BLOCK_MARKERS = listOf(
    "unsupported_country", "unsupported_region", "app-unavailable-in-region", "not available in your country",
    "not available in your region", "isn't available in your country", "not supported in your country",
    "unavailable in your region",
)

private suspend fun probe(svc: Svc, socks: Int): Probe {
    val start = currentTimeMillis()
    val r = withTimeoutOrNull(9_000) {
        runCatching {
            httpJson(
                method = "GET",
                url = svc.url,
                headers = mapOf("User-Agent" to "Mozilla/5.0 (Linux; Android 14) SamVPN/${AppInfo.versionName}"),
                body = null,
                connectTimeoutMs = 8_000,
                readTimeoutMs = 8_000,
                socksPort = socks,
            )
        }.getOrNull()
    }
    val ms = currentTimeMillis() - start
    if (r == null) return Probe(Access.Error, ms, null)
    val body = r.body.take(200_000).lowercase()
    val access = when {
        r.code == 403 || r.code == 451 -> Access.Blocked
        BLOCK_MARKERS.any { it in body } -> Access.Blocked
        r.code in 200..399 || r.code == 401 -> Access.Ok
        else -> Access.Error
    }
    return Probe(access, ms, r.code)
}

/** Row inside Settings › Routing that opens the service access test. */
@Composable
internal fun ServiceAccessEntryRow(onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp),
    ) {
        Text(
            stringResource(Res.string.svc_test_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            stringResource(Res.string.svc_test_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun ServiceAccessSheet(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val results = remember { mutableStateMapOf<String, Probe>() }
    var running by remember { mutableStateOf(false) }
    var notConnected by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberAppSheetState()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp),
        ) {
            Text(
                stringResource(Res.string.svc_test_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            Button(
                enabled = !running,
                onClick = {
                    val socks = VpnManager.activeSocksPort
                    if (VpnManager.status.value.state != ConnectionState.Connected || socks == null) {
                        notConnected = true
                        return@Button
                    }
                    notConnected = false
                    running = true
                    results.clear()
                    scope.launch {
                        val gate = Semaphore(5)
                        (AI_SERVICES + SOCIAL_SERVICES).map { svc ->
                            async { gate.withPermit { results[svc.name] = probe(svc, socks) } }
                        }.awaitAll()
                        running = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (running) Res.string.svc_test_running else Res.string.svc_test_start))
            }
            if (notConnected) {
                Spacer(Modifier.height(8.dp))
                Text(stringResource(Res.string.svc_test_connect_first), color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(12.dp))
            Section(stringResource(Res.string.svc_test_ai), AI_SERVICES, results)
            Spacer(Modifier.height(12.dp))
            Section(stringResource(Res.string.svc_test_social), SOCIAL_SERVICES, results)
        }
    }
}

@Composable
private fun Section(title: String, list: List<Svc>, results: Map<String, Probe>) {
    val ok = stringResource(Res.string.svc_test_ok)
    val blocked = stringResource(Res.string.svc_test_blocked)
    val error = stringResource(Res.string.svc_test_error)
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(4.dp))
    list.forEach { svc ->
        val p = results[svc.name]
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(svc.name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
            val label = when (p?.access) {
                null -> "—"
                Access.Ok -> "✅ $ok · ${p.ms} ms"
                Access.Blocked -> "⛔ $blocked"
                Access.Error -> "❌ $error" + (p.code?.let { " ($it)" } ?: "")
            }
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

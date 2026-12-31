package dev.cluvex.zedsecure.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cluvex.zedsecure.data.config.ConfigRepository
import dev.cluvex.zedsecure.platform.currentTimeMillis
import dev.cluvex.zedsecure.ui.components.QrCode
import dev.cluvex.zedsecure.ui.components.rememberQrSide
import androidx.compose.foundation.layout.size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import dev.cluvex.zedsecure.ui.format.ltrIsolate
import dev.cluvex.zedsecure.ui.platform.LocalPlatform
import dev.cluvex.zedsecure.ui.platform.TvReceiveSession
import dev.cluvex.zedsecure.ui.platform.TvSendResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** The JSON the phone sends: `{"v":1,"subs":[{"name","url"}],"links":["vless://…"]}`. */
object SamTvPayload {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val importScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun build(subs: List<Pair<String, String>>, links: List<String>): String = buildJsonObject {
        put("v", 1)
        putJsonArray("subs") { subs.forEach { (name, url) -> addJsonObject { put("name", name); put("url", url) } } }
        putJsonArray("links") { links.forEach { add(it) } }
    }.toString()

    /** Imports through the app's normal paths: subscriptions are added (or reused) and updated, links imported. */
    fun import(repo: ConfigRepository, body: String): Boolean {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return false
        var any = false
        (root["subs"] as? JsonArray).orEmpty().forEach { e ->
            val o = e as? JsonObject ?: return@forEach
            val url = o["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (!(url.startsWith("https://") || url.startsWith("http://")) || url.length > 4096) return@forEach
            val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().take(80)
            val id = repo.subscriptions.value.firstOrNull { it.url.trim() == url }?.id ?: repo.addSubscription(name, url).id
            any = true
            importScope.launch { runCatching { repo.updateSubscription(id) } }
        }
        val links = (root["links"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
            .filter { it.contains("://") && it.length <= 16_384 }
        if (links.isNotEmpty()) {
            val added = repo.importText(links.joinToString("\n")).getOrNull() ?: 0
            if (added > 0) any = true
        }
        return any
    }
}

// ---------------------------------------------------------------- TV side: «دریافت از گوشی»

@Composable
internal fun TvReceivePage(contentPadding: PaddingValues, modifier: Modifier) {
    val platform = LocalPlatform.current
    val repo = LocalBackupRepository.current
    val backend = platform.tvTransfer
    var session by remember { mutableStateOf<TvReceiveSession?>(null) }
    var state by remember { mutableIntStateOf(0) } // 0 waiting, 1 received, 2 expired/failed, 3 no LAN
    var attempt by remember { mutableIntStateOf(0) }
    var now by remember { mutableStateOf(currentTimeMillis()) }

    DisposableEffect(attempt) {
        state = 0
        val s = if (backend == null || repo == null) null else backend.startReceiver(
            onPayload = { body -> SamTvPayload.import(repo, body) },
            onFinish = { ok -> state = if (ok) 1 else 2 },
        )
        session = s
        if (s == null) state = 3
        onDispose { s?.stop() }
    }
    LaunchedEffect(attempt) {
        while (true) {
            now = currentTimeMillis()
            delay(1_000)
        }
    }

    SettingsPageScaffold(
        title = "دریافت از گوشی",
        subtitle = "سرورها و اشتراک را از گوشی به این دستگاه بفرستید",
        art = SettingsArts.Tv,
        contentPadding = contentPadding,
        modifier = modifier,
    ) {
        val p = samPaletteForTools()
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
                .clip(RoundedCornerShape(24.dp)).background(p.raised).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val s = session
            when {
                state == 1 -> {
                    Text("دریافت شد ✓", color = p.good, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("اشتراک و سرورها اضافه شدند و اشتراک در حال به‌روزرسانی است.", color = p.text2, textAlign = TextAlign.Center)
                }
                state == 3 -> {
                    Text("این دستگاه به Wi-Fi یا شبکهٔ کابلی وصل نیست.", color = p.bad, textAlign = TextAlign.Center)
                    Text("تلویزیون و گوشی باید به یک مودم (یک شبکهٔ Wi-Fi) وصل باشند.", color = p.text2, textAlign = TextAlign.Center)
                }
                state == 2 || s == null || now > s.deadlineMs -> {
                    Text("زمان دریافت تمام شد یا کد چند بار اشتباه وارد شد.", color = p.bad, textAlign = TextAlign.Center)
                }
                else -> {
                    val instructions = "در گوشی: تنظیمات › امنیت و ابزارها › ارسال به تلویزیون، سپس این QR را اسکن کنید."
                    val left = ((s.deadlineMs - now) / 1000).coerceAtLeast(0)
                    // The whole code must fit above the bottom bar on a 960x540dp TV (720p and 1080p alike):
                    // its side is what the window leaves after the header, the paddings and the bar.
                    val reserve = contentPadding.calculateTopPadding() + contentPadding.calculateBottomPadding() +
                        if (platform.isTv) 200.dp else 330.dp
                    val side = rememberQrSide(reserve = reserve, max = if (platform.isTv) 340.dp else 300.dp)
                    val qrFocus = remember { FocusRequester() }
                    if (platform.isTv) {
                        // TV: initial focus on the code, so it is scrolled fully into view with the focus ring.
                        LaunchedEffect(s) {
                            delay(350)
                            runCatching { qrFocus.requestFocus() }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            QrCode(s.url, Modifier.size(side).focusRequester(qrFocus).clip(RoundedCornerShape(16.dp)))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(instructions, color = p.text)
                                Text("یا دستی وارد کنید:", color = p.text2)
                                Text(ltrIsolate("${s.host}:${s.port}"), color = p.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                Text("کد: " + ltrIsolate(s.code), color = p.accent, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                                Text("زمان باقی‌مانده: ${left / 60}:${(left % 60).toString().padStart(2, '0')}", color = p.text2)
                            }
                        }
                    } else {
                        Text(instructions, color = p.text, textAlign = TextAlign.Center)
                        QrCode(s.url, Modifier.widthIn(max = side).fillMaxWidth().clip(RoundedCornerShape(16.dp)))
                        Text("یا دستی وارد کنید:", color = p.text2)
                        Text(ltrIsolate("${s.host}:${s.port}"), color = p.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("کد: " + ltrIsolate(s.code), color = p.accent, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Text("زمان باقی‌مانده: ${left / 60}:${(left % 60).toString().padStart(2, '0')}", color = p.text2)
                    }
                }
            }
            if (state != 0 || (session?.let { now > it.deadlineMs } == true)) {
                Button(onClick = { attempt++ }) { Text(if (state == 1) "دریافت دوباره" else "تلاش دوباره") }
            }
        }
    }
}

// ---------------------------------------------------------------- phone side: «انتقال به تلویزیون»

@Composable
internal fun TvSendPage(contentPadding: PaddingValues, modifier: Modifier) {
    val platform = LocalPlatform.current
    val repo = LocalBackupRepository.current
    val backend = platform.tvTransfer
    val scope = rememberCoroutineScope()
    val subs by (repo?.subscriptions ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())).collectAsState()
    val profiles by (repo?.profiles ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())).collectAsState()
    val linkSubs = subs.filter { it.url.startsWith("http") }
    val servers = remember(profiles) {
        profiles.filter { it.subscriptionId.isBlank() }.mapNotNull { p -> repo?.shareLinkOf(p)?.let { p.name to it } }.take(200)
    }
    val pickedSubs = remember { mutableStateListOf<String>() }
    val pickedLinks = remember { mutableStateListOf<String>() }
    LaunchedEffect(linkSubs.size) { if (pickedSubs.isEmpty()) pickedSubs.addAll(linkSubs.map { it.id }) }
    var status by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var manualHost by remember { mutableStateOf("") }
    var manualCode by remember { mutableStateOf("") }
    val p = samPaletteForTools()

    fun send(target: String, code: String?) {
        if (backend == null) return
        val payload = SamTvPayload.build(
            linkSubs.filter { it.id in pickedSubs }.map { it.name to it.url },
            servers.filter { it.second in pickedLinks }.map { it.second },
        )
        if (pickedSubs.isEmpty() && pickedLinks.isEmpty()) {
            status = "اول اشتراک یا سروری را برای ارسال انتخاب کنید."; ok = false; return
        }
        sending = true
        status = "در حال ارسال…"; ok = false
        scope.launch {
            val r = backend.send(target, code, payload)
            sending = false
            ok = r == TvSendResult.Ok
            status = when (r) {
                TvSendResult.Ok -> "ارسال شد ✓"
                TvSendResult.WrongCode -> "کد اشتباه است. کد روی صفحهٔ تلویزیون را دوباره بررسی کنید."
                TvSendResult.Unreachable -> "تلویزیون پیدا نشد. گوشی و تلویزیون باید به یک Wi-Fi وصل باشند."
                TvSendResult.Timeout -> "زمان اتصال تمام شد. Wi-Fi هر دو دستگاه را بررسی و دوباره امتحان کنید."
                TvSendResult.Expired -> "زمان دریافت در تلویزیون تمام شده. در تلویزیون «تلاش دوباره» را بزنید."
                TvSendResult.TooLarge -> "حجم انتخاب زیاد است؛ سرورهای کمتری انتخاب کنید."
                TvSendResult.BadTarget -> "این QR یا آدرس مربوط به «دریافت از گوشی» سام وی‌پی‌ان نیست."
                TvSendResult.Rejected -> "تلویزیون چیزی برای افزودن پیدا نکرد."
            }
        }
    }

    SettingsPageScaffold(
        title = "انتقال به تلویزیون",
        subtitle = "اشتراک و سرورها را با اسکن QR به تلویزیون بفرستید",
        art = SettingsArts.Tv,
        contentPadding = contentPadding,
        modifier = modifier,
    ) {
        Text(
            "در تلویزیون: تنظیمات › امنیت و ابزارها › «دریافت از گوشی» را باز کنید. هر دو دستگاه باید به یک Wi-Fi وصل باشند.",
            color = p.text2,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()
                .clip(RoundedCornerShape(22.dp)).background(p.raised).padding(14.dp),
        ) {
            Text("اشتراک‌ها", color = p.text, fontWeight = FontWeight.SemiBold)
            if (linkSubs.isEmpty()) Text("اشتراکی ثبت نشده.", color = p.text2)
            linkSubs.forEach { s ->
                PickRow(s.name, s.id in pickedSubs, p) { v -> if (v) pickedSubs.add(s.id) else pickedSubs.remove(s.id) }
            }
            if (servers.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("سرورهای جداگانه", color = p.text, fontWeight = FontWeight.SemiBold)
                servers.forEach { (name, link) ->
                    PickRow(name, link in pickedLinks, p) { v -> if (v) pickedLinks.add(link) else pickedLinks.remove(link) }
                }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !sending && platform.supportsQrScan,
                onClick = { platform.scanQrCode { text -> if (text != null) send(text, null) } },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("اسکن QR تلویزیون") }
            Text("اگر دوربین کار نکرد، آدرس و کد روی تلویزیون را وارد کنید:", color = p.text2)
            OutlinedTextField(
                value = manualHost,
                onValueChange = { manualHost = it.take(30) },
                label = { Text("آدرس (مثلاً 192.168.1.5:41234)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = manualCode,
                onValueChange = { manualCode = it.uppercase().take(6) },
                label = { Text("کد ۶ حرفی") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                enabled = !sending && manualHost.isNotBlank() && manualCode.length == 6,
                onClick = { send(manualHost, manualCode) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("ارسال") }
            status?.let { Text(it, color = if (ok) p.good else p.text, fontWeight = if (ok) FontWeight.Bold else FontWeight.Normal, fontSize = if (ok) 20.sp else 14.sp) }
        }
    }
}

@Composable
private fun PickRow(label: String, checked: Boolean, p: dev.cluvex.zedsecure.ui.sam.SamPalette, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, color = p.text, maxLines = 1, modifier = Modifier.weight(1f))
    }
}

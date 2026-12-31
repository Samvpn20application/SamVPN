package dev.cluvex.zedsecure.tv

import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import dev.cluvex.zedsecure.data.config.ConfigRepository
import dev.cluvex.zedsecure.domain.model.AppDesign
import dev.cluvex.zedsecure.domain.model.AppSettings
import dev.cluvex.zedsecure.platform.KeyValueStore
import dev.cluvex.zedsecure.ui.MainScaffold
import dev.cluvex.zedsecure.ui.platform.LocalPlatform
import dev.cluvex.zedsecure.ui.platform.Platform
import dev.cluvex.zedsecure.ui.theme.ZedSecureTheme
import dev.cluvex.zedsecure.ui.tv.TvFocusDebug
import dev.cluvex.zedsecure.ui.tv.TvFocusRingKey
import dev.cluvex.zedsecure.ui.tv.TvState
import org.robolectric.Shadows.shadowOf

/** In-memory store for ConfigRepository. */
class MemStore : KeyValueStore {
    private val map = HashMap<String, Any?>()
    override fun getString(key: String): String? = map[key] as? String
    override fun putString(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
    override fun putInt(key: String, value: Int) { map[key] = value }
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

/** A fixed LAN receiver session for the TV «دریافت از گوشی» page (no sockets). */
class FakeTransfer : dev.cluvex.zedsecure.ui.platform.TvTransferBackend {
    var started = 0
    override fun lanAddress(): String = HOST
    override fun startReceiver(onPayload: (String) -> Boolean, onFinish: (Boolean) -> Unit): dev.cluvex.zedsecure.ui.platform.TvReceiveSession {
        started++
        return dev.cluvex.zedsecure.ui.platform.TvReceiveSession(URL, HOST, PORT, CODE, System.currentTimeMillis() + 10 * 60_000L) {}
    }
    override suspend fun send(target: String, code: String?, payload: String) = dev.cluvex.zedsecure.ui.platform.TvSendResult.Unreachable

    companion object {
        const val HOST = "192.168.1.23"
        const val PORT = 41234
        const val CODE = "K7P2QX"
        const val URL = "samvpn-tv://$HOST:$PORT/$CODE"
    }
}

/** A TV (or, with [tv] = false, phone) platform with no OS side effects; the first-run intro is marked as seen. */
class FakeTvPlatform(private val tv: Boolean = true, private val transfer: FakeTransfer = FakeTransfer()) : Platform {
    override val tvTransfer: dev.cluvex.zedsecure.ui.platform.TvTransferBackend get() = transfer
    override fun copyToClipboard(text: String) {}
    override fun readClipboard(): String? = null
    override fun shareText(text: String) {}
    override fun openUri(url: String) {}
    override fun toast(message: String) {}
    override fun samPref(key: String): String? = if (key == "sam_intro_v1") "1" else prefs[key]
    override fun setSamPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
    override val isTv: Boolean get() = tv
    private val prefs = HashMap<String, String>()
}

typealias TvRule = AndroidComposeTestRule<*, ComponentActivity>

/** Drives the real MainScaffold on a (Robolectric) TV with D-pad key events, like the remote does. */
class TvHarness(private val rule: TvRule, private val design: AppDesign, private val isTv: Boolean = true) {
    val transfer = FakeTransfer()
    val repo = ConfigRepository(MemStore())
    var toggles = 0
    val tv: TvState get() = TvFocusDebug.state ?: error("TvRoot did not install a TvState: the scaffold is not in TV mode")

    init {
        TvFocusDebug.state = null
        TvFocusDebug.trace = mutableListOf()
    }

    /** The last D-pad decisions (TvFocus trace), for failure messages. */
    fun trace(n: Int = 14): String = TvFocusDebug.trace.orEmpty().takeLast(n).joinToString("\n    ", prefix = "\n    ")

    fun clearTrace() { TvFocusDebug.trace?.clear() }

    private val settleMs = System.getProperty("tv.settle")?.toLongOrNull() ?: 450L

    fun launch(profiles: Int = 0) {
        if (profiles > 0) {
            val links = (1..profiles).joinToString("\n") { i ->
                "vless://11111111-2222-3333-4444-${"%012d".format(i)}@10.0.${i / 250}.${i % 250 + 1}:443" +
                    "?encryption=none&security=none&type=tcp#Server-$i"
            }
            repo.importText(links).getOrThrow()
        }
        val settings = AppSettings(
            appDesign = design,
            onboardingVersion = dev.cluvex.zedsecure.ui.onboarding.ONBOARDING_VERSION,
            autoCheckUpdates = false,
            reduceMotion = true,
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ZedSecureTheme(
                darkTheme = true,
                design = settings.appDesign,
                bento = settings.bento,
                glass = settings.glass,
                noir = settings.noir,
                reduceMotion = true,
                animateColors = false,
            ) {
                CompositionLocalProvider(LocalPlatform provides FakeTvPlatform(isTv, transfer)) {
                    MainScaffold(
                        settings = settings,
                        configRepository = repo,
                        onToggleConnection = { toggles++ },
                        onImportZsx = {},
                        onUpdateSettings = {},
                        onLanguage = {},
                    )
                }
            }
        }
        // The window hands focus to the Compose view, as Android does when a TV activity starts.
        rule.runOnUiThread { rule.activity.window.decorView.findViewById<android.view.View>(android.R.id.content).requestFocus() }
        settle(1500)
    }

    fun settle(ms: Long = settleMs) {
        var t = 0L
        while (t < ms) {
            rule.mainClock.advanceTimeBy(16)
            shadowOf(Looper.getMainLooper()).idle()
            t += 16
        }
        rule.waitForIdle()
    }

    /** One remote button press (down + up) through the activity, as the system delivers it. */
    fun press(keyCode: Int) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        } else {
            rule.runOnUiThread {
                val now = SystemClock.uptimeMillis()
                rule.activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                rule.activity.dispatchKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, keyCode, 0))
            }
        }
        settle()
    }

    fun focusedNodes(): List<SemanticsNode> =
        rule.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

    fun focused(): SemanticsNode? = focusedNodes().lastOrNull()

    fun focusedLabel(): String {
        val node = focused() ?: return "<none>"
        val texts = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        val desc = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        return listOfNotNull(texts, desc).joinToString(" / ").ifBlank { "#${node.id}@${node.boundsInRoot}" }
    }

    fun ringRects(): List<Rect> =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(TvFocusRingKey), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .mapNotNull { it.config.getOrNull(TvFocusRingKey) }

    fun state(): String = "screen=${tv.screen} nav=${tv.navHasFocus} connect=${tv.connectHasFocus} focused=${focusedLabel()}"
}

/** Geometry helpers shared by the QR / settings / clipping tests (merged semantics tree, root px). */
fun TvRule.navTop(): Float {
    val navItems = onAllNodes(
        androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(dev.cluvex.zedsecure.ui.tv.TV_NAV_TAG)) and
            androidx.compose.ui.test.hasClickAction(),
    ).fetchSemanticsNodes(atLeastOneRootRequired = false)
    return navItems.map { it.boundsInRoot.top }.filter { it > 0f }.minOrNull() ?: windowHeightPx()
}

fun TvRule.windowHeightPx(): Float = activity.window.decorView.height.toFloat()

fun TvRule.windowWidthPx(): Float = activity.window.decorView.width.toFloat()

fun TvRule.density(): Float = activity.resources.displayMetrics.density

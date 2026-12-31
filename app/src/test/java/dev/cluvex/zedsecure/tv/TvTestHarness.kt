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

/** A TV platform with no OS side effects; the first-run intro is marked as seen. */
class FakeTvPlatform : Platform {
    override fun copyToClipboard(text: String) {}
    override fun readClipboard(): String? = null
    override fun shareText(text: String) {}
    override fun openUri(url: String) {}
    override fun toast(message: String) {}
    override fun samPref(key: String): String? = if (key == "sam_intro_v1") "1" else prefs[key]
    override fun setSamPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
    override val isTv: Boolean get() = true
    private val prefs = HashMap<String, String>()
}

typealias TvRule = AndroidComposeTestRule<*, ComponentActivity>

/** Drives the real MainScaffold on a (Robolectric) TV with D-pad key events, like the remote does. */
class TvHarness(private val rule: TvRule, private val design: AppDesign) {
    val repo = ConfigRepository(MemStore())
    var toggles = 0
    val tv: TvState get() = TvFocusDebug.state ?: error("TvRoot did not install a TvState: the scaffold is not in TV mode")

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
                CompositionLocalProvider(LocalPlatform provides FakeTvPlatform()) {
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

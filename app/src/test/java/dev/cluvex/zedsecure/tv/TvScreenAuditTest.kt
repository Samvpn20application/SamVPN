package dev.cluvex.zedsecure.tv

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.cluvex.zedsecure.domain.model.AppDesign
import dev.cluvex.zedsecure.ui.settings.SettingsNavBus
import dev.cluvex.zedsecure.ui.settings.SettingsPage
import dev.cluvex.zedsecure.ui.tv.TV_CONTENT_TAG
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every Settings page on a 960x540dp TV (1080p xhdpi; 720p tvdpi has the same dp size), in every design:
 * opening it must not crash, the content must get D-pad focus from the bar (UP), and every text on the page
 * must be fully visible above the bottom bar at some point while pressing DOWN (nothing stays clipped under
 * the bar or the insets), and DOWN must end on the bar.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvScreenAuditTest(private val design: AppDesign) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun designs(): List<Array<Any>> = AppDesignsUnderTest.map { arrayOf<Any>(it) }

        /** Pages that need a live engine / network / an AI key are skipped; all others are audited. */
        val SKIP = setOf(SettingsPage.AiChat, SettingsPage.Map, SettingsPage.SpeedTest, SettingsPage.DnsScanner, SettingsPage.Tor, SettingsPage.TorBridges)
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val h by lazy { TvHarness(rule, design) }

    private fun texts(): List<SemanticsNode> =
        rule.onAllNodes(hasAnyAncestor(hasTestTag(TV_CONTENT_TAG)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .filter {
                val b = it.boundsInRoot
                b.width > 1f && b.height > 1f && b.right > 0f && b.left < rule.windowWidthPx() &&
                    it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text }?.isNotBlank() == true
            }

    private fun label(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty().take(40)

    /** Returns problems found on the page on show (empty when it is fine). */
    private fun auditCurrent(name: String): List<String> {
        val problems = mutableListOf<String>()
        h.clearTrace()
        rule.runOnUiThread { h.tv.focusNav() }
        h.settle()
        val seenTop = HashSet<Int>()
        val seenBottom = HashSet<Int>()
        val all = LinkedHashMap<Int, String>()
        fun look() {
            val navTop = rule.navTop()
            for (n in texts()) {
                all.getOrPut(n.id) { label(n) }
                val b = n.boundsInRoot
                if (b.top >= -0.5f && b.top < navTop) seenTop += n.id
                if (b.bottom <= navTop + 0.5f && b.bottom > 0f) seenBottom += n.id
            }
        }
        look()
        h.press(KeyEvent.KEYCODE_DPAD_UP)
        look()
        if (h.focusedNodes().isEmpty() && !h.tv.navHasFocus) problems += "$name: UP from the bar left nothing focused (${h.state()})"
        var presses = 0
        while (!h.tv.navHasFocus && presses < 45) {
            h.press(KeyEvent.KEYCODE_DPAD_DOWN)
            presses++
            look()
            if (h.focusedNodes().isEmpty()) {
                problems += "$name: focus lost after DOWN #$presses"
                break
            }
        }
        if (!h.tv.navHasFocus) problems += "$name: DOWN x$presses did not end on the bottom bar (${h.state()})${h.trace(10)}"
        val clipped = all.filterKeys { it !in seenTop || it !in seenBottom }
        if (clipped.isNotEmpty()) problems += "$name: never fully visible above the bar: ${clipped.values.take(6)} (bar top ${rule.navTop()})${h.trace(8)}"
        return problems
    }

    @Test
    fun everySettingsPageIsReachableAndNotClipped() {
        h.launch()
        val problems = mutableListOf<String>()
        problems += auditCurrent("Home")
        for (page in SettingsPage.entries.filter { it !in SKIP }) {
            val r = runCatching {
                rule.runOnUiThread { SettingsNavBus.open(page) }
                h.settle(1000)
                auditCurrent(page.name)
            }
            problems += r.getOrElse { listOf("${page.name}: crashed: ${it::class.simpleName}: ${it.message?.take(200)}") }
        }
        println("TV-AUDIT [$design] " + if (problems.isEmpty()) "OK" else problems.joinToString("\n  ", prefix = "\n  "))
        assertTrue("[$design] TV screen audit:\n  " + problems.joinToString("\n  "), problems.isEmpty())
    }
}

/** On a phone the hand-off entry keeps its phone label «ارسال به تلویزیون». */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-port-xxhdpi")
class PhoneTransferLabelTest(private val design: AppDesign) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun designs(): List<Array<Any>> = AppDesignsUnderTest.map { arrayOf<Any>(it) }
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun phoneKeepsSendToTv() {
        val h = TvHarness(rule, design, isTv = false)
        h.launch()
        rule.runOnUiThread { SettingsNavBus.open(SettingsPage.TvHub) }
        h.settle(1200)
        val tv = rule.onAllNodes(hasText(SEND_TO_TV, substring = false), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        val phone = rule.onAllNodes(hasText(SEND_TO_PHONE, substring = false), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        assertTrue("[$design] phone hub lost «$SEND_TO_TV»", tv.isNotEmpty())
        assertTrue("[$design] phone shows the TV label «$SEND_TO_PHONE»", phone.isEmpty())
    }
}

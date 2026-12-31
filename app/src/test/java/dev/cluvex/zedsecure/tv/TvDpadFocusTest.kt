package dev.cluvex.zedsecure.tv

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.cluvex.zedsecure.domain.model.AppDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Android TV remote (D-pad) focus on the real MainScaffold, in every app design, on a 1080p television
 * configuration: initial focus, the accent focus ring, DOWN to the bottom bar, the Settings tab with OK,
 * UP/BACK back into the content, and focus never lost while scrolling long lists.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvDpadFocusTest(private val design: AppDesign) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun designs(): List<Array<Any>> = listOf(AppDesign.Noir, AppDesign.Bento, AppDesign.Glass, AppDesign.Pixel).map { arrayOf<Any>(it) }
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val h by lazy { TvHarness(rule, design) }

    private fun assertSomethingFocused(step: String) {
        assertTrue("[$design] focus lost at $step (${h.state()})", h.focusedNodes().isNotEmpty())
    }

    private fun assertRingOnFocused(step: String) {
        val node = h.focused()
        assertNotNull("[$design] nothing focused at $step", node)
        node!!
        val rings = h.ringRects()
        assertTrue("[$design] no focus ring at $step (${h.state()})", rings.isNotEmpty())
        val b = node.boundsInRoot
        val tol = 3f
        val match = rings.any { r ->
            abs(r.left - b.left) <= tol && abs(r.top - b.top) <= tol && abs(r.right - b.right) <= tol && abs(r.bottom - b.bottom) <= tol
        }
        assertTrue("[$design] focus ring $rings does not surround the focused item $b at $step", match)
    }

    /** DOWN until the bottom bar has focus; focus must never be lost on the way. */
    private fun downToNav(max: Int, step: String): Int {
        repeat(max) { i ->
            if (h.tv.navHasFocus) return i
            h.press(KeyEvent.KEYCODE_DPAD_DOWN)
            assertSomethingFocused("$step DOWN #${i + 1}")
        }
        assertTrue("[$design] DOWN x$max never reached the bottom bar ($step; ${h.state()})${h.trace()}", h.tv.navHasFocus)
        return max
    }

    /** From the bottom bar, move along the tabs and press OK until [screen] is open. */
    private fun openTab(screen: String) {
        assertTrue("[$design] bar not focused before opening $screen (${h.state()})", h.tv.navHasFocus)
        if (h.tv.screen == screen) return
        for (dir in listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT)) {
            repeat(7) {
                h.press(dir)
                assertSomethingFocused("tab move to $screen")
                h.press(KeyEvent.KEYCODE_DPAD_CENTER)
                if (h.tv.screen == screen) return
            }
        }
        fail("[$design] could not open $screen from the bottom bar with LEFT/RIGHT + OK (${h.state()})")
    }

    @Test
    fun initialFocusLandsOnConnectWithAccentRing() {
        h.launch()
        assertEquals("Home", h.tv.screen)
        assertTrue("[$design] initial focus is not on the connect control (${h.state()})", h.tv.connectHasFocus)
        assertSomethingFocused("start")
        assertRingOnFocused("start")
    }

    @Test
    fun okOnConnectTogglesConnection() {
        h.launch()
        assertTrue("[$design] connect not focused (${h.state()})", h.tv.connectHasFocus)
        h.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("[$design] OK on the connect control did not toggle the connection", 1, h.toggles)
    }

    @Test
    fun downReachesBarAndSettingsOpensWithOk() {
        h.launch()
        downToNav(12, "home")
        assertRingOnFocused("bar")
        openTab("Settings")
        assertEquals("Settings", h.tv.screen)
        assertSomethingFocused("settings opened")
    }

    @Test
    fun settingsListDownReachesBarThenUpAndBackReturn() {
        h.launch()
        downToNav(12, "home")
        openTab("Settings")
        // UP enters the settings content.
        h.press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("[$design] UP from the bar did not enter the content (${h.state()})", !h.tv.navHasFocus)
        assertSomethingFocused("settings content")
        assertRingOnFocused("settings content")
        // Scroll the whole list with DOWN; it ends on the bar.
        val tops = HashSet<Float>()
        repeat(80) { i ->
            if (h.tv.navHasFocus) return@repeat
            h.focused()?.boundsInRoot?.top?.let { tops += it }
            h.press(KeyEvent.KEYCODE_DPAD_DOWN)
            assertSomethingFocused("settings DOWN #${i + 1}")
        }
        assertTrue("[$design] DOWN through the settings list never reached the bar (${h.state()})", h.tv.navHasFocus)
        // UP returns to the content (the item focused last).
        h.press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("[$design] UP from the bar did not return to the content (${h.state()})", !h.tv.navHasFocus)
        assertSomethingFocused("settings UP back")
        assertRingOnFocused("settings UP back")
        // BACK first brings focus to the bar, a second BACK goes Home.
        h.press(KeyEvent.KEYCODE_BACK)
        assertTrue("[$design] BACK from the content did not focus the bar (${h.state()})", h.tv.navHasFocus)
        assertEquals("Settings", h.tv.screen)
        h.press(KeyEvent.KEYCODE_BACK)
        assertEquals("[$design] second BACK did not go Home", "Home", h.tv.screen)
        assertSomethingFocused("home after BACK")
    }

    @Test
    fun longServerListKeepsFocusWhileScrolling() {
        h.launch(profiles = 60)
        downToNav(12, "home")
        openTab("Servers")
        h.press(KeyEvent.KEYCODE_DPAD_UP)
        // Noir shows the connection status pill above its dock (part of the bar chrome) once a server is
        // active: the first UP may land there, the next one enters the list.
        if (h.tv.navHasFocus) h.press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("[$design] UP from the bar did not enter the server list (${h.state()})", !h.tv.navHasFocus)
        val seen = LinkedHashSet<String>()
        var presses = 0
        while (!h.tv.navHasFocus && presses < 140) {
            assertSomethingFocused("servers DOWN #$presses")
            seen += h.focusedLabel()
            h.press(KeyEvent.KEYCODE_DPAD_DOWN)
            presses++
        }
        assertTrue("[$design] focus visited only ${seen.size} items: $seen", seen.size >= 10)
        assertTrue("[$design] DOWN x$presses through 60 servers never reached the bar (${h.state()})", h.tv.navHasFocus)
        assertNotNull(h.focused())
    }
}

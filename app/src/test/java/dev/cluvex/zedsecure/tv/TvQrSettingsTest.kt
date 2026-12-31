package dev.cluvex.zedsecure.tv

import android.app.Application
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.cluvex.zedsecure.domain.model.AppDesign
import dev.cluvex.zedsecure.ui.components.QR_TEST_TAG
import dev.cluvex.zedsecure.ui.settings.SettingsNavBus
import dev.cluvex.zedsecure.ui.settings.SettingsPage
import dev.cluvex.zedsecure.ui.tv.TV_CONTENT_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

const val SEND_TO_TV = "ارسال به تلویزیون"
const val SEND_TO_PHONE = "ارسال به گوشی"

/** Decodes a QR from a rendered bitmap with ZXing (as a phone camera app would). */
fun decodeQr(bmp: Bitmap): String {
    val w = bmp.width
    val h = bmp.height
    val px = IntArray(w * h)
    bmp.getPixels(px, 0, w, 0, 0, w, h)
    val bb = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, px)))
    return QRCodeReader().decode(bb, mapOf(DecodeHintType.TRY_HARDER to true)).text
}

private fun lum(c: Int): Int = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000

/**
 * Checks a rendered QR: pure black/white modules (contrast), and at least 4 modules of white quiet zone on
 * every side (corners within [cornerPx] are skipped: the TV page rounds the code's corners).
 */
fun assertQrQuietZoneAndContrast(bmp: Bitmap, cornerPx: Int, what: String) {
    val w = bmp.width
    val h = bmp.height
    fun corner(x: Int, y: Int) = (x < cornerPx || x >= w - cornerPx) && (y < cornerPx || y >= h - cornerPx)
    var minX = w; var minY = h; var maxX = -1; var maxY = -1
    var darkMax = 0; var lightMin = 255
    for (y in 0 until h) for (x in 0 until w) {
        if (corner(x, y)) continue
        val l = lum(bmp.getPixel(x, y))
        if (l < 128) {
            darkMax = maxOf(darkMax, l)
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
        } else {
            lightMin = minOf(lightMin, l)
        }
    }
    assertTrue("$what: no dark modules drawn", maxX > minX && maxY > minY)
    // Module size from the top-left finder pattern: its first row is 7 dark modules.
    var run = 0
    while (minX + run < w && lum(bmp.getPixel(minX + run, minY + 1)) < 128) run++
    val module = run / 7f
    assertTrue("$what: module of $module px is too small to scan", module >= 2f)
    val quiet = 4 * module - 1.5f
    assertTrue("$what: quiet zone left ${minX}px < 4 modules (${module}px)", minX >= quiet)
    assertTrue("$what: quiet zone top ${minY}px < 4 modules", minY >= quiet)
    assertTrue("$what: quiet zone right ${w - 1 - maxX}px < 4 modules", w - 1 - maxX >= quiet)
    assertTrue("$what: quiet zone bottom ${h - 1 - maxY}px < 4 modules", h - 1 - maxY >= quiet)
    assertTrue("$what: dark modules not black enough (max luminance $darkMax)", darkMax <= 40)
    assertTrue("$what: light modules not white enough (min luminance $lightMin)", lightMin >= 215)
}

/**
 * The reported TV bugs on the real MainScaffold, in every design, on an Android TV configuration:
 * 1) the TV hand-off entry reads «ارسال به گوشی» on TV (never «ارسال به تلویزیون»);
 * 2/3/5) the «دریافت از گوشی» QR is fully visible above the bottom bar (or reachable by D-pad scrolling),
 *    square, big enough, has a 4-module quiet zone, black-on-white contrast and decodes to the session URL;
 * 4) D-pad DOWN through the Settings root visits every row in order, keeps the focused row visible above
 *    the bar with the focus ring on it, and reaches the bar only after the last row.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class TvQrSettingsBase(private val design: AppDesign) {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    protected val h by lazy { TvHarness(rule, design) }

    abstract val resolution: String

    private val tag get() = "[$design $resolution]"

    private fun textNodes(exact: String): List<SemanticsNode> =
        rule.onAllNodes(hasText(exact, substring = false), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

    private fun open(page: SettingsPage) {
        rule.runOnUiThread { SettingsNavBus.open(page) }
        h.settle(1200)
    }

    @Test
    fun tvTransferLabelReadsSendToPhone() {
        h.launch()
        open(SettingsPage.Root)
        assertTrue("$tag Settings root has no «$SEND_TO_PHONE» entry", textNodes(SEND_TO_PHONE).isNotEmpty())
        assertTrue("$tag Settings root still shows «$SEND_TO_TV» on TV", textNodes(SEND_TO_TV).isEmpty())
        for (page in listOf(SettingsPage.TvHub, SettingsPage.Security)) {
            open(page)
            assertTrue("$tag $page has no «$SEND_TO_PHONE» label", textNodes(SEND_TO_PHONE).isNotEmpty())
            assertTrue("$tag $page still shows «$SEND_TO_TV» on TV", textNodes(SEND_TO_TV).isEmpty())
        }
    }

    private fun qrNode(): SemanticsNode? =
        rule.onAllNodes(hasTestTag(QR_TEST_TAG), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()

    private fun visibleAboveBar(r: Rect): Boolean =
        r.top >= -0.5f && r.bottom <= rule.navTop() + 0.5f && r.left >= -0.5f && r.right <= rule.windowWidthPx() + 0.5f

    @Test
    fun receiveQrIsFullyVisibleAboveBarAndScans() {
        h.launch()
        open(SettingsPage.TvReceive)
        assertTrue("$tag the receive page did not start a LAN session", h.transfer.started >= 1)
        var qr = qrNode()
        assertTrue("$tag no QR on the «دریافت از گوشی» page", qr != null)
        var presses = 0
        while (!visibleAboveBar(qr!!.boundsInRoot) && presses < 8) {
            h.press(KeyEvent.KEYCODE_DPAD_DOWN)
            presses++
            qr = qrNode() ?: break
        }
        val b = qr!!.boundsInRoot
        assertTrue(
            "$tag QR $b is not fully visible above the bottom bar (top ${rule.navTop()}, window ${rule.windowWidthPx()}x${rule.windowHeightPx()}) even after $presses DOWN",
            visibleAboveBar(b),
        )
        val d = rule.density()
        assertTrue("$tag QR is not square: $b", abs(b.width - b.height) <= 2f)
        assertTrue("$tag QR is only ${b.width / d}dp wide (min 140dp)", b.width / d >= 140f)
        // TV: the code is focusable and gets the initial focus, so the ring shows and the page scrolls to it.
        val focusable = qr.config.getOrNull(SemanticsProperties.Focused)
        assertTrue("$tag QR is not focusable on TV", focusable != null)
        val img = rule.onNode(hasTestTag(QR_TEST_TAG), useUnmergedTree = true).captureToImage().asAndroidBitmap()
        assertEquals("$tag QR does not decode to the receiver URL", FakeTransfer.URL, decodeQr(img))
        assertQrQuietZoneAndContrast(img, cornerPx = (17 * d).toInt(), what = "$tag receive QR")
    }

    /** Rows of the settings list: focusable nodes in the content area grouped by their top edge. */
    private fun contentFocusables(): List<SemanticsNode> =
        rule.onAllNodes(
            hasAnyAncestor(hasTestTag(TV_CONTENT_TAG)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Focused),
        ).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .filter { it.boundsInRoot.width > 1f && it.boundsInRoot.height > 1f }

    private fun focusedMerged(): SemanticsNode? =
        rule.onAllNodes(isFocused()).fetchSemanticsNodes(atLeastOneRootRequired = false).lastOrNull()

    @Test
    fun settingsDpadDownVisitsEveryRowInOrderBeforeTheBar() {
        h.launch()
        open(SettingsPage.Root)
        rule.runOnUiThread { h.tv.focusNav() }
        h.settle()
        h.press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("$tag UP from the bar did not enter the settings (${h.state()})", !h.tv.navHasFocus && focusedMerged() != null)
        // Walk to the top first.
        var guard = 0
        var last: Int? = null
        while (guard++ < 80) {
            h.press(KeyEvent.KEYCODE_DPAD_UP)
            val id = focusedMerged()?.id
            assertTrue("$tag UP #$guard lost focus (${h.state()})${h.trace()}", id != null)
            if (id == last) break
            last = id
        }
        val items = contentFocusables()
        assertTrue("$tag settings has only ${items.size} focusable items", items.size >= 5)
        // Rows (same top within 4px) in layout order; DOWN must visit at least one item of every row.
        val rows = items.sortedBy { it.boundsInRoot.top }.fold(mutableListOf<MutableList<SemanticsNode>>()) { acc, n ->
            val row = acc.lastOrNull()
            if (row != null && abs(row.first().boundsInRoot.top - n.boundsInRoot.top) <= 4f) row += n else acc += mutableListOf(n)
            acc
        }
        val rowOf = HashMap<Int, Int>()
        rows.forEachIndexed { i, row -> row.forEach { rowOf[it.id] = i } }
        val startRow = focusedMerged()?.id?.let { rowOf[it] }
        assertEquals("$tag UP did not reach the first settings row (${h.state()})", 0, startRow)
        val visitedRows = mutableListOf(0)
        var presses = 0
        while (!h.tv.navHasFocus && presses < 160) {
            h.press(KeyEvent.KEYCODE_DPAD_DOWN)
            presses++
            if (h.tv.navHasFocus) break
            val f = focusedMerged()
            assertTrue("$tag focus lost after DOWN #$presses (${h.state()})${h.trace()}", f != null)
            val r = rowOf[f!!.id]
            assertTrue("$tag DOWN #$presses focused something outside the settings rows: ${h.focusedLabel()}${h.trace()}", r != null)
            if (r != visitedRows.last()) visitedRows += r!!
            val b = f.boundsInRoot
            assertTrue(
                "$tag focused row $r ($b) is not scrolled into view above the bar (top ${rule.navTop()}) after DOWN #$presses",
                b.top >= -0.5f && b.bottom <= rule.navTop() + 0.5f,
            )
            assertTrue("$tag no focus ring after DOWN #$presses", h.ringRects().isNotEmpty())
        }
        assertTrue("$tag DOWN x$presses never reached the bottom bar (${h.state()})${h.trace()}", h.tv.navHasFocus)
        assertEquals(
            "$tag DOWN skipped or reordered settings rows: visited $visitedRows of ${rows.size} rows${h.trace(30)}",
            (0 until rows.size).toList(),
            visitedRows,
        )
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvQrSettings1080pTest(design: AppDesign) : TvQrSettingsBase(design) {
    override val resolution = "1920x1080"

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun designs(): List<Array<Any>> = AppDesignsUnderTest.map { arrayOf<Any>(it) }
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-land-television-tvdpi")
class TvQrSettings720pTest(design: AppDesign) : TvQrSettingsBase(design) {
    override val resolution = "1280x720"

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun designs(): List<Array<Any>> = AppDesignsUnderTest.map { arrayOf<Any>(it) }
    }
}

val AppDesignsUnderTest = listOf(AppDesign.Noir, AppDesign.Bento, AppDesign.Glass, AppDesign.Pixel)

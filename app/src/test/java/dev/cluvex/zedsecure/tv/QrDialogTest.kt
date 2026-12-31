package dev.cluvex.zedsecure.tv

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.cluvex.zedsecure.domain.model.AppDesign
import dev.cluvex.zedsecure.domain.model.AppSettings
import dev.cluvex.zedsecure.ui.components.QR_TEST_TAG
import dev.cluvex.zedsecure.ui.components.QrDialog
import dev.cluvex.zedsecure.ui.platform.LocalPlatform
import dev.cluvex.zedsecure.ui.theme.ZedSecureTheme
import dev.cluvex.zedsecure.ui.tv.TvRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two QR share dialogs (a server link from Servers, a subscription URL from Subscriptions) use QrDialog. */
val QR_SAMPLES = listOf(
    "server" to "vless://11111111-2222-3333-4444-555555555555@203.0.113.10:443?encryption=none&security=reality" +
        "&sni=www.example.com&fp=chrome&pbk=Zt2bH9n4qkqJ9cH2l4bF3F2yQm0b6z8XWw7yq3Qx1Vg&sid=6ba85179e30d4fc2" +
        "&type=grpc&serviceName=grpc-service&flow=#SamVPN%20Germany%201",
    "subscription" to "https://sub.example.com/api/v1/client/subscribe?token=0123456789abcdef0123456789abcdef&flag=v2ray",
)

/**
 * QrDialog (server / subscription share QR) on TV and phone screens: the whole code is inside the dialog,
 * the dialog fits the screen, the code is big enough, keeps a 4-module quiet zone with black-on-white
 * contrast, is focusable on TV (so the remote can scroll to it), and decodes to exactly the shared text.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class QrDialogBase(private val sample: Pair<String, String>) {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    abstract val tv: Boolean
    abstract val screen: String

    private fun settle() {
        repeat(60) {
            rule.mainClock.advanceTimeBy(16)
            shadowOf(Looper.getMainLooper()).idle()
        }
        rule.waitForIdle()
    }

    @Test
    fun qrDialogFitsAndScans() {
        val s = AppSettings(appDesign = AppDesign.Noir, reduceMotion = true)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ZedSecureTheme(darkTheme = true, design = s.appDesign, bento = s.bento, glass = s.glass, noir = s.noir, reduceMotion = true, animateColors = false) {
                CompositionLocalProvider(LocalPlatform provides FakeTvPlatform(tv)) {
                    TvRoot(isTv = tv, accent = Color(0xFFFFC94D)) {
                        QrDialog(
                            title = "QR",
                            text = sample.second,
                            copyLabel = "Copy",
                            shareLabel = "Share",
                            closeLabel = "Close",
                            unsupportedLabel = "too large",
                            onCopy = {},
                            onShare = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        settle()
        val what = "[${sample.first} QR, $screen]"
        val dialog = rule.onNode(isDialog()).fetchSemanticsNode()
        val qr = rule.onNode(hasTestTag(QR_TEST_TAG), useUnmergedTree = true).fetchSemanticsNode()
        val d = rule.density()
        val q = qr.boundsInWindow
        val dw = dialog.boundsInWindow
        assertTrue("$what dialog ${dw} is taller than the screen ${rule.windowHeightPx()}", dw.height <= rule.windowHeightPx() + 1f)
        assertTrue(
            "$what QR $q is clipped by the dialog $dw",
            q.top >= dw.top - 0.5f && q.bottom <= dw.bottom + 0.5f && q.left >= dw.left - 0.5f && q.right <= dw.right + 0.5f,
        )
        assertTrue("$what QR is only ${q.width / d}dp (min 140dp)", q.width / d >= 140f)
        if (tv) assertTrue("$what QR is not focusable on TV", qr.config.getOrNull(SemanticsProperties.Focused) != null)
        val img = rule.onNode(hasTestTag(QR_TEST_TAG), useUnmergedTree = true).captureToImage().asAndroidBitmap()
        assertEquals("$what QR does not decode to the shared text", sample.second, decodeQr(img))
        assertQrQuietZoneAndContrast(img, cornerPx = 0, what = what)
    }
}

private fun samples(): List<Array<Any>> = QR_SAMPLES.map { arrayOf<Any>(it) }

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class QrDialogTv1080pTest(sample: Pair<String, String>) : QrDialogBase(sample) {
    override val tv = true
    override val screen = "TV 1920x1080"

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{index}")
        fun params(): List<Array<Any>> = samples()
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-land-television-tvdpi")
class QrDialogTv720pTest(sample: Pair<String, String>) : QrDialogBase(sample) {
    override val tv = true
    override val screen = "TV 1280x720"

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{index}")
        fun params(): List<Array<Any>> = samples()
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-port-xxhdpi")
class QrDialogPhoneTest(sample: Pair<String, String>) : QrDialogBase(sample) {
    override val tv = false
    override val screen = "phone portrait"

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{index}")
        fun params(): List<Array<Any>> = samples()
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w891dp-h411dp-land-xxhdpi")
class QrDialogPhoneLandscapeTest(sample: Pair<String, String>) : QrDialogBase(sample) {
    override val tv = false
    override val screen = "phone landscape"

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{index}")
        fun params(): List<Array<Any>> = samples()
    }
}

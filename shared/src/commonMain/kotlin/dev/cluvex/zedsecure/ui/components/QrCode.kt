package dev.cluvex.zedsecure.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.cluvex.zedsecure.platform.QrMatrix
import dev.cluvex.zedsecure.platform.encodeQr
import dev.cluvex.zedsecure.ui.tv.tvFocusableBlock
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.widthIn
import dev.cluvex.zedsecure.ui.platform.appVerticalScroll

/** Quiet zone the QR spec asks for (in modules) around the code; drawn by [QrCode] itself. */
const val QR_QUIET_MODULES = 4

/**
 * The dark-module bounding box of [m] (trims any margin the platform encoder added), so [QrCode] can draw
 * exactly [QR_QUIET_MODULES] of white around it on every platform.
 */
internal fun qrTrimmed(m: QrMatrix): QrMatrix {
    var minX = m.size; var minY = m.size; var maxX = -1; var maxY = -1
    for (y in 0 until m.size) for (x in 0 until m.size) if (m[x, y]) {
        if (x < minX) minX = x
        if (y < minY) minY = y
        if (x > maxX) maxX = x
        if (y > maxY) maxY = y
    }
    if (maxX < 0) return m
    val n = maxOf(maxX - minX, maxY - minY) + 1
    val dark = BooleanArray(n * n)
    for (y in 0 until n) for (x in 0 until n) {
        val sx = minX + x
        val sy = minY + y
        dark[y * n + x] = sx < m.size && sy < m.size && m[sx, sy]
    }
    return QrMatrix(n, dark)
}

/**
 * Integer-pixel layout of a QR of [modules] modules (quiet zone included) in a square of [sidePx]:
 * every module is the same whole number of pixels, so the code stays crisp (no seams or uneven modules
 * from fractional sizes and anti-aliasing, which made it hard to scan on TVs).
 */
internal fun qrModulePx(sidePx: Float, modules: Int): Int = maxOf(1, kotlin.math.floor(sidePx / modules).toInt())

/**
 * The side a QR may use on this screen: at most [max], and at most the window height minus [reserve]
 * (header, bottom bar, insets), never below [min]. Keeps the whole code on screen on 720p/1080p TVs.
 */
@Composable
fun rememberQrSide(reserve: Dp, max: Dp, min: Dp = 140.dp): Dp {
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val heightDp = with(density) { window.height.toDp() }
    val widthDp = with(density) { window.width.toDp() }
    if (window.height <= 0) return max
    val fit = minOf(heightDp - reserve, widthDp - 48.dp)
    return fit.coerceIn(min, max)
}

/**
 * A QR code: black modules on white with the full quiet zone, drawn on whole pixels. Tagged "qr-code"
 * for tests; on TV it is focusable so the remote can reach it and the page scrolls it into view.
 */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { encodeQr(text)?.let(::qrTrimmed) }
    Surface(
        color = Color.White,
        modifier = modifier
            .testTag(QR_TEST_TAG)
            .semantics { contentDescription = "QR" }
            .tvFocusableBlock(),
    ) {
        if (matrix == null) return@Surface
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            val modules = matrix.size + QR_QUIET_MODULES * 2
            val px = qrModulePx(size.minDimension, modules)
            val total = px * modules
            val ox = kotlin.math.floor((size.width - total) / 2f) + QR_QUIET_MODULES * px
            val oy = kotlin.math.floor((size.height - total) / 2f) + QR_QUIET_MODULES * px
            for (y in 0 until matrix.size) {
                var x = 0
                while (x < matrix.size) {
                    if (!matrix[x, y]) { x++; continue }
                    val start = x
                    while (x < matrix.size && matrix[x, y]) x++
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(ox + start * px, oy + y * px),
                        size = Size(((x - start) * px).toFloat(), px.toFloat()),
                    )
                }
            }
        }
    }
}

const val QR_TEST_TAG = "qr-code"

@Composable
fun QrDialog(
    title: String,
    text: String,
    copyLabel: String,
    shareLabel: String,
    closeLabel: String,
    unsupportedLabel: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val encodable = remember(text) { encodeQr(text) != null }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = { dev.cluvex.zedsecure.ui.tv.TvFocusHost {
            Column(
                Modifier.fillMaxWidth().appVerticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (encodable) {
                    // Title, the link text and the buttons need ~250dp; the code gets the rest (TV: 540dp tall).
                    QrCode(text, Modifier.widthIn(max = rememberQrSide(reserve = 250.dp, max = 360.dp)).fillMaxWidth())
                } else {
                    Box(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(unsupportedLabel, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } },
        confirmButton = { dev.cluvex.zedsecure.ui.tv.TvFocusHost { TextButton(onClick = onDismiss) { Text(closeLabel) } } },
        dismissButton = { dev.cluvex.zedsecure.ui.tv.TvFocusHost {
            Row2(
                first = { TextButton(onClick = onCopy) { Text(copyLabel) } },
                second = { TextButton(onClick = onShare) { Text(shareLabel) } },
            )
        } },
    )
}

@Composable
private fun Row2(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        first()
        second()
    }
}

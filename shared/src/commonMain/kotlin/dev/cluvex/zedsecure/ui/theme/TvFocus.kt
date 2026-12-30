package dev.cluvex.zedsecure.ui.theme

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Visible D-pad focus ring for Android TV: white outer + violet inner, readable on any background. */
object TvFocusIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = TvFocusNode(interactionSource)
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = 0x7F01
}

private class TvFocusNode(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
    private var focused = false
    override fun onAttach() {
        coroutineScope.launch {
            var count = 0
            source.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> count++
                    is FocusInteraction.Unfocus -> count--
                    else -> Unit
                }
                val now = count > 0
                if (now != focused) { focused = now; invalidateDraw() }
            }
        }
    }
    override fun ContentDrawScope.draw() {
        drawContent()
        if (!focused) return
        val outer = 3.dp.toPx()
        val inner = 2.dp.toPx()
        val radius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
        drawRoundRect(Color.White, Offset(outer / 2, outer / 2),
            Size(size.width - outer, size.height - outer), radius, style = Stroke(outer))
        val inset = outer + inner / 2
        drawRoundRect(Color(0xFF8B5CF6), Offset(inset, inset),
            Size(size.width - inset * 2, size.height - inset * 2), radius, style = Stroke(inner))
    }
}

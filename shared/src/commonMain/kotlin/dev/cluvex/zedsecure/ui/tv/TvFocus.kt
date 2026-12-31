package dev.cluvex.zedsecure.ui.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusTargetModifierNode
import androidx.compose.ui.focus.Focusability
import androidx.compose.ui.focus.getFocusedRect
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusManager
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * SamVPN Android TV support. Everything here is a no-op unless [LocalTv] holds a [TvState], which
 * [TvRoot] provides only when the platform reports a TV (UiModeManager television / FEATURE_LEANBACK),
 * so the phone UI is untouched.
 */
@Stable
class TvState {
    /** Attached to the selected tab of whichever bottom bar the active design draws. */
    val navRequester = FocusRequester()

    /** Attached to the home screen's connect control in every design. */
    val connectRequester = FocusRequester()

    /** Attached to the screen content area (a focus group that restores its last focused item). */
    val contentRequester = FocusRequester()

    /** True while focus is anywhere inside the bottom bar. */
    var navHasFocus by mutableStateOf(false)

    /** The top-level screen on show (TopDestination name), for UI tests and diagnostics. */
    var screen by mutableStateOf("")

    /** True while focus is anywhere inside the screen content area. */
    var contentHasFocus by mutableStateOf(false)

    /** True while the home connect control has focus. */
    var connectHasFocus by mutableStateOf(false)

    /** Vertical scroll containers on show (newest last): D-pad scrolls them when no focusable item is left. */
    internal val scrollers = mutableListOf<TvScroller>()

    internal var scope: CoroutineScope? = null

    /**
     * The scroll container D-pad should move: the innermost one holding focus, else the biggest one on show
     * (hidden or collapsed containers with no viewport never count).
     */
    internal fun activeScroller(): ScrollState? =
        scrollers.lastOrNull { it.hasFocus && it.state.viewportSize > 0 }?.state
            ?: scrollers.filter { it.state.viewportSize > 0 }.maxByOrNull { it.state.viewportSize }?.state

    /** Scrolls the active scroll container a step in [forward] direction; false when it can't move. */
    fun scrollStep(forward: Boolean): Boolean {
        val s = activeScroller() ?: return false
        val can = if (forward) s.canScrollForward else s.canScrollBackward
        if (!can) return false
        val step = s.viewportSize * 0.4f
        val sc = scope ?: return false
        TvFocusDebug.log { "scrollStep forward=$forward value=${s.value}/${s.maxValue} viewport=${s.viewportSize}" }
        sc.launch { s.animateScrollBy(if (forward) step else -step) }
        return true
    }

    fun focusNav(): Boolean = runCatching { navRequester.requestFocus() }.isSuccess

    fun focusConnect(): Boolean = runCatching { connectRequester.requestFocus() }.isSuccess

    fun focusContent(): Boolean = runCatching { contentRequester.requestFocus() }.isSuccess
}

val LocalTv = staticCompositionLocalOf<TvState?> { null }

/** Test tags of the content area and the bottom bar container on TV. */
const val TV_CONTENT_TAG = "tv-content"
const val TV_NAV_TAG = "tv-nav"

/** Minimum D-pad target on TV (M3 components honour it; phones keep the default 48dp). */
val TvMinTarget = 56.dp

/** Bounds of the focus ring a [TvFocusBox] draws, exposed to semantics so UI tests can assert it. */
val TvFocusRingKey = SemanticsPropertyKey<Rect>("TvFocusRing")
var SemanticsPropertyReceiver.tvFocusRing by TvFocusRingKey

internal class TvScroller(val state: ScrollState) {
    var hasFocus = false
}

/** Test hook: how many times a focus ring frame was drawn. */
object TvFocusDebug {
    /** When non-null, D-pad decisions are appended here (UI tests print it on failure). */
    var trace: MutableList<String>? = null

    internal inline fun log(msg: () -> String) {
        trace?.let { if (it.size < 4000) it += msg() }
    }

    var ringDraws: Int = 0

    /** The live [TvState] (for UI tests). */
    var state: TvState? = null
}

/**
 * Where a focused item should sit in a scrollable on TV: inside [0.12, 0.72] of the viewport, so it is
 * never hidden under the pinned bottom bar (which overlays the bottom ~25% in Noir/Glass/Bento) and the
 * next row stays visible. Items already in that band don't scroll.
 */
fun tvScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
    if (containerSize <= 0f) return 0f
    val top = containerSize * 0.12f
    val bottom = containerSize * 0.72f
    val leading = offset
    val trailing = offset + size
    return when {
        leading >= top && trailing <= bottom -> 0f
        size > bottom - top -> leading - top
        leading < top -> leading - top
        else -> trailing - bottom
    }
}

@OptIn(ExperimentalFoundationApi::class)
private object TvBringIntoViewSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        tvScrollDistance(offset, size, containerSize)
}

/**
 * Wraps the whole app on TV: provides [LocalTv], TV-sized touch targets, a scroll spec that keeps the
 * focused item above the bottom bar, stronger focus ripples (also inside dialogs), and the focus ring.
 * On a phone it calls [content] directly.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TvRoot(isTv: Boolean, accent: Color, content: @Composable () -> Unit) {
    if (!isTv) {
        content()
        return
    }
    val state = remember { TvState() }
    state.scope = androidx.compose.runtime.rememberCoroutineScope()
    TvFocusDebug.state = state
    CompositionLocalProvider(
        LocalTv provides state,
        LocalBringIntoViewSpec provides TvBringIntoViewSpec,
        LocalMinimumInteractiveComponentSize provides TvMinTarget,
        LocalRippleConfiguration provides RippleConfiguration(
            color = Color.Unspecified,
            rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.28f, hoveredAlpha = 0.08f, pressedAlpha = 0.14f),
        ),
        LocalTvAccent provides accent,
    ) {
        TvFocusBox(Modifier.fillMaxSize(), root = true) { content() }
    }
}

val LocalTvAccent = staticCompositionLocalOf { Color(0xFFFFC94D) }

/**
 * A Box that, on TV, draws a glowing ring in the design's accent around whichever focusable inside it
 * has focus (works for items drawn with `indication = null`, which several designs use). With [root]
 * it also makes D-pad DOWN fall back to the bottom bar when nothing lies below.
 * On a phone it is a plain Box.
 */
@Composable
fun TvFocusBox(modifier: Modifier = Modifier, root: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    if (LocalTv.current == null) {
        Box(modifier, content = content)
        return
    }
    Box(modifier.tvFocusRing(root), content = content)
}

/** The focus-ring (and, for [root], DOWN-fallback) behaviour of [TvFocusBox] as a modifier. TV only. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tvFocusRing(root: Boolean): Modifier {
    val tv = LocalTv.current ?: return this
    val accent = LocalTvAccent.current
    val focusManager = LocalFocusManager.current
    val holder = remember { TvRingHolder() }
    var target by remember { mutableStateOf<Rect?>(null) }
    var burst by remember { mutableIntStateOf(0) }
    val anim = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    val alpha = remember { Animatable(0f) }

    fun poll() {
        val r = holder.node?.focusedRect()?.takeIf { it.width > 1f && it.height > 1f }
        if (r != target) target = r
    }
    holder.onFocusChange = {
        poll()
        burst++
    }

    // Follow the focused item for a moment after every key / focus change, so scroll and
    // bring-into-view animations are tracked frame by frame (bounded: no idle-time work).
    LaunchedEffect(burst) {
        repeat(45) {
            withFrameNanos { }
            poll()
        }
    }

    LaunchedEffect(target) {
        val t = target
        if (t == null) {
            alpha.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
            return@LaunchedEffect
        }
        val jump = alpha.value < 0.05f || (t.width == anim.value.width && t.height == anim.value.height &&
            kotlin.math.abs(t.left - anim.value.left) < 1f)
        if (jump) anim.snapTo(t) else anim.animateTo(t, spring(dampingRatio = 0.85f, stiffness = 1100f))
        alpha.animateTo(1f, spring(stiffness = Spring.StiffnessMedium))
    }

    val ringNow = target
    val ringMod = Modifier
        .then(TvRingAnchorElement(holder))
        .onGloballyPositioned { poll() }
        .onFocusedBoundsChanged { poll() }
        .onPreviewKeyEvent {
            burst++
            false
        }
        .semantics { ringNow?.let { tvFocusRing = it } }
        .then(
            if (root) {
                // Vertical D-pad is handled before the focused item sees it, so a focused text field
                // (e.g. "Search settings") or slider can't trap focus. Scroll containers reach under the
                // pinned bar, so plain 2D search can miss them: DOWN with nothing below lands on the bar,
                // UP from the bar re-enters the content (restoring the last focused item).
                Modifier.onPreviewKeyEvent { e ->
                    when {
                        e.type != KeyEventType.KeyDown -> false
                        e.key == Key.DirectionDown && !tv.navHasFocus -> {
                            tvMoveDown(tv, focusManager) { holder.node?.focusedRect() }
                            true
                        }
                        e.key == Key.DirectionUp && tv.navHasFocus -> {
                            if (!focusManager.moveFocus(FocusDirection.Up) && !tv.focusContent()) tv.scrollStep(forward = false)
                            true
                        }
                        e.key == Key.DirectionUp -> {
                            // At the top there is nothing to go to: keep focus (an unhandled UP made Android move
                            // focus out of the Compose view, leaving no focused item and no ring).
                            if (!focusManager.moveFocus(FocusDirection.Up)) tv.scrollStep(forward = false)
                            true
                        }
                        else -> false
                    }
                }.onKeyEvent { e ->
                    // LEFT/RIGHT nobody handled (e.g. at the edge of a row): move focus ourselves and consume, so
                    // the framework never hands focus outside the Compose view. Sliders etc. consume them first.
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key) {
                        Key.DirectionLeft -> { focusManager.moveFocus(FocusDirection.Left); true }
                        Key.DirectionRight -> { focusManager.moveFocus(FocusDirection.Right); true }
                        else -> false
                    }
                }
            } else {
                Modifier
            },
        )
    return this.then(ringMod).drawRingOver(
        rect = { if (target == null && alpha.value <= 0.01f) null else anim.value },
        alpha = { alpha.value },
        accent = accent,
    )
}

/**
 * D-pad DOWN while the content (not the bottom bar) has focus. The bottom bar is pinned over the content,
 * so plain 2D search often prefers a bar tab to the next list item hidden under it (the next settings row
 * after a section gap, or one not laid out yet): focus jumped straight to the bar. Here the bar is taken
 * only when the content has nothing further down: first the 2D neighbour inside the content, else the next
 * item in reading order that lies below the current one (item by item, the list scrolls it into view),
 * else a scroll step for trailing text with nothing focusable, and only then the bar.
 */
internal fun tvMoveDown(tv: TvState, fm: FocusManager, focusedRect: () -> Rect?) {
    val before = focusedRect()
    val moved = fm.moveFocus(FocusDirection.Down)
    TvFocusDebug.log { "DOWN from $before: 2D moved=$moved nav=${tv.navHasFocus} now=${focusedRect()}" }
    if (moved) {
        if (!tv.navHasFocus || before == null) return
        // 2D search left the content for the bar: go back and look for a later item below.
        val restored = tv.focusContent() && !tv.navHasFocus
        TvFocusDebug.log { "  restore content=$restored now=${focusedRect()}" }
        if (!restored) { tv.focusNav(); return }
    } else if (before == null) {
        tv.focusNav()
        return
    }
    if (tvNextBelow(tv, fm, before, focusedRect)) return
    if (tv.navHasFocus) return
    if (tv.scrollStep(forward = true)) {
        // Keep the item that had focus (Next may have moved sideways): restore it via the content group.
        return
    }
    tv.focusNav()
}

/** Moves with Next (reading order) until an item strictly below [before] has focus; false if none. */
private fun tvNextBelow(tv: TvState, fm: FocusManager, before: Rect, focusedRect: () -> Rect?): Boolean {
    repeat(24) {
        val ok = fm.moveFocus(FocusDirection.Next)
        TvFocusDebug.log { "  Next ok=$ok nav=${tv.navHasFocus} now=${focusedRect()}" }
        if (!ok || tv.navHasFocus) return false
        val r = focusedRect() ?: return false
        if (r.top < before.top - 1f) return false // wrapped around to the top
        if (r.top >= before.top + minOf(before.height, 8f) - 0.5f && r.top > before.top + 0.5f) return true
    }
    return false
}

/**
 * A block with no click action (a QR code, a long text card) that the remote must still be able to reach,
 * so the page scrolls it fully into view and the focus ring shows where you are. TV only.
 */
@Composable
fun Modifier.tvFocusableBlock(): Modifier {
    LocalTv.current ?: return this
    return this.focusable()
}

/** Registers [state] as a scroll container on show, so D-pad can scroll text with nothing focusable. TV only. */
@Composable
fun Modifier.tvScrollTarget(state: ScrollState): Modifier {
    val tv = LocalTv.current ?: return this
    val entry = remember(state) { TvScroller(state) }
    androidx.compose.runtime.DisposableEffect(tv, entry) {
        tv.scrollers.add(entry)
        onDispose { tv.scrollers.remove(entry) }
    }
    return this.onFocusChanged { entry.hasFocus = it.hasFocus }
}

/** Bridges the composable ring to its anchor node (a never-focusable focus group around the content). */
private class TvRingHolder {
    var node: TvRingAnchorNode? = null
    var onFocusChange: () -> Unit = {}
}

private class TvRingAnchorNode(var holder: TvRingHolder) : DelegatingNode() {
    private val group = delegate(FocusTargetModifierNode(Focusability.Never) { _, _ -> holder.onFocusChange() })

    /** Bounds of the focused descendant in this node's (= the host's) coordinates, or null. */
    fun focusedRect(): Rect? = if (isAttached) runCatching { group.getFocusedRect() }.getOrNull() else null

    override fun onAttach() {
        holder.node = this
    }

    override fun onDetach() {
        if (holder.node === this) holder.node = null
    }
}

private class TvRingAnchorElement(val holder: TvRingHolder) : ModifierNodeElement<TvRingAnchorNode>() {
    override fun create() = TvRingAnchorNode(holder)

    override fun update(node: TvRingAnchorNode) {
        node.holder = holder
        holder.node = node
    }

    override fun equals(other: Any?): Boolean = other is TvRingAnchorElement && other.holder === holder

    override fun hashCode(): Int = holder.hashCode()
}

private fun Modifier.drawRingOver(rect: () -> Rect?, alpha: () -> Float, accent: Color): Modifier =
    this.then(
        Modifier.drawWithContent {
            drawContent()
            val r = rect() ?: return@drawWithContent
            val a = alpha()
            if (a <= 0.01f || r.width <= 0f) return@drawWithContent
            val stroke = 3.dp.toPx()
            val gap = 3.dp.toPx()
            val glow = 9.dp.toPx()
            val outer = Rect(r.left - gap, r.top - gap, r.right + gap, r.bottom + gap)
            val radius = min(min(outer.width, outer.height) / 2f, 22.dp.toPx())
            drawRoundRect(
                color = accent.copy(alpha = 0.22f * a),
                topLeft = Offset(outer.left - glow / 2f, outer.top - glow / 2f),
                size = Size(outer.width + glow, outer.height + glow),
                cornerRadius = CornerRadius(radius + glow / 2f),
                style = Stroke(glow),
            )
            drawRoundRect(
                color = accent.copy(alpha = a),
                topLeft = outer.topLeft,
                size = outer.size,
                cornerRadius = CornerRadius(radius),
                style = Stroke(stroke),
            )
            TvFocusDebug.ringDraws++
        },
    )

/**
 * For dialog / bottom-sheet content (their own window, which the app-wide ring can't reach): on TV wraps
 * it in a Column (so stacked children keep stacking) that draws the focus ring; on a phone it is a no-op.
 */
@Composable
fun TvFocusHost(content: @Composable () -> Unit) {
    if (LocalTv.current == null) {
        content()
    } else {
        androidx.compose.foundation.layout.Column(Modifier.tvFocusRing(root = false)) { content() }
    }
}

/** The selected tab of a bottom bar: BACK / DOWN-fallback / initial focus land here on TV. */
@Composable
fun Modifier.tvNavItem(selected: Boolean): Modifier {
    val tv = LocalTv.current ?: return this
    return if (selected) this.focusRequester(tv.navRequester) else this
}

/** The screen content area: UP from the bar returns to the item focused last (TV only). */
@Composable
fun Modifier.tvContentGroup(): Modifier {
    val tv = LocalTv.current ?: return this
    return this.testTag(TV_CONTENT_TAG).onFocusChanged { tv.contentHasFocus = it.hasFocus }
        .focusRequester(tv.contentRequester).focusRestorer().focusGroup()
}

/** The bottom bar's container: tracks whether focus is inside it (TV only). */
@Composable
fun Modifier.tvNavGroup(): Modifier {
    val tv = LocalTv.current ?: return this
    return this.testTag(TV_NAV_TAG).onFocusChanged { tv.navHasFocus = it.hasFocus }.focusGroup()
}

/**
 * The home connect control. Pass [onToggle] for controls that are drag/tap-only (slide, hold) so the
 * remote's OK button can toggle them (they also become focusable); for click + long-click controls pass it
 * with [focusable] = false so OK toggles on release instead of waiting on the long-press logic.
 * Plain clickable controls just get the focus requester.
 */
@Composable
fun Modifier.tvConnectTarget(onToggle: (() -> Unit)? = null, focusable: Boolean = onToggle != null): Modifier {
    val tv = LocalTv.current ?: return this
    val toggle by rememberUpdatedState(onToggle)
    var m = this.onFocusChanged { tv.connectHasFocus = it.hasFocus }.focusRequester(tv.connectRequester)
    if (onToggle != null) {
        m = m
            .onPreviewKeyEvent { e ->
                if (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter) {
                    if (e.type == KeyEventType.KeyUp) toggle?.invoke()
                    true
                } else {
                    false
                }
            }
        if (focusable) m = m.focusable()
    }
    return m
}

/** Makes a pointer-only control (e.g. Glass tab cells) focusable and OK-clickable on TV only. */
@Composable
fun Modifier.tvClickable(onClick: () -> Unit): Modifier {
    LocalTv.current ?: return this
    return this.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
}

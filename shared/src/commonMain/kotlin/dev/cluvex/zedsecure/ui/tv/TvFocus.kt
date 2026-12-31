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
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.composed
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

    /** True while the home connect control has focus. */
    var connectHasFocus by mutableStateOf(false)

    /** Scroll states of the scrollable screens on show (newest last), so D-pad can scroll text-only pages. */
    val scrolls = mutableListOf<androidx.compose.foundation.ScrollState>()

    /** Set while the root DOWN handler runs: the content group then refuses to hand focus to the bar. */
    var guardDown = false
    var exitCancelled = false

    fun activeScroll(): androidx.compose.foundation.ScrollState? = scrolls.lastOrNull()

    fun focusNav(): Boolean = runCatching { navRequester.requestFocus() }.isSuccess

    fun focusConnect(): Boolean = runCatching { connectRequester.requestFocus() }.isSuccess

    fun focusContent(): Boolean = runCatching { contentRequester.requestFocus() }.isSuccess
}

val LocalTv = staticCompositionLocalOf<TvState?> { null }

/** Minimum D-pad target on TV (M3 components honour it; phones keep the default 48dp). */
val TvMinTarget = 56.dp

/** Bounds of the focus ring a [TvFocusBox] draws, exposed to semantics so UI tests can assert it. */
val TvFocusRingKey = SemanticsPropertyKey<Rect>("TvFocusRing")
var SemanticsPropertyReceiver.tvFocusRing by TvFocusRingKey

/** Test hook: how many times a focus ring frame was drawn. */
object TvFocusDebug {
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
        // A phone layout stretched over a 16:9 screen looks oversized: on TV draw everything a touch
        // denser and keep the app in a centred column, with the theme background filling the sides.
        val base = androidx.compose.ui.platform.LocalDensity.current
        val tvDensity = androidx.compose.ui.unit.Density(base.density * TvDensityScale, base.fontScale)
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize().background(androidx.compose.material3.MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides tvDensity) {
                TvFocusBox(
                    Modifier.fillMaxHeight().widthIn(max = TvContentMaxWidth).fillMaxWidth(),
                    root = true,
                ) { content() }
            }
        }
    }
}

/** TV only: how much denser than the system density the UI is drawn (0.88 → ~1090×615 dp on 1080p). */
const val TvDensityScale = 0.88f

/** TV only: the app column's widest size, so lists and cards don't stretch edge to edge. */
val TvContentMaxWidth = 820.dp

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
    val scope = androidx.compose.runtime.rememberCoroutineScope()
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
                            // Move to the next item inside the screen first; only when nothing focusable is
                            // left below, scroll the page (text, QR codes) and finally go to the bar.
                            tv.exitCancelled = false
                            tv.guardDown = true
                            val moved = try { focusManager.moveFocus(FocusDirection.Down) } finally { tv.guardDown = false }
                            if (!moved || tv.exitCancelled) {
                                val sc = tv.activeScroll()
                                if (sc != null && sc.canScrollForward) {
                                    val step = (sc.viewportSize * 0.4f).coerceAtLeast(120f)
                                    scope.launch { sc.animateScrollBy(step) }
                                } else {
                                    tv.focusNav()
                                }
                            }
                            true
                        }
                        e.key == Key.DirectionUp && !tv.navHasFocus -> {
                            if (!focusManager.moveFocus(FocusDirection.Up)) {
                                val sc = tv.activeScroll()
                                if (sc != null && sc.canScrollBackward) {
                                    val step = (sc.viewportSize * 0.4f).coerceAtLeast(120f)
                                    scope.launch { sc.animateScrollBy(-step) }
                                }
                            }
                            true
                        }
                        e.key == Key.DirectionUp && tv.navHasFocus -> {
                            if (!focusManager.moveFocus(FocusDirection.Up)) tv.focusContent()
                            true
                        }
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
    return this
        .focusRequester(tv.contentRequester)
        .focusRestorer()
        .focusProperties {
            onExit = {
                if (tv.guardDown && requestedFocusDirection == FocusDirection.Down) {
                    tv.exitCancelled = true
                    cancelFocusChange()
                }
            }
        }
        .focusGroup()
}

/** The bottom bar's container: tracks whether focus is inside it (TV only). */
@Composable
fun Modifier.tvNavGroup(): Modifier {
    val tv = LocalTv.current ?: return this
    return this.onFocusChanged { tv.navHasFocus = it.hasFocus }.focusGroup()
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


/** Registers a screen's [androidx.compose.foundation.ScrollState] with [TvState] while it is shown (TV only). */
fun tvTrackScroll(modifier: Modifier, state: androidx.compose.foundation.ScrollState): Modifier =
    modifier.then(
        androidx.compose.ui.Modifier.composed {
            val tv = LocalTv.current
            if (tv != null) {
                androidx.compose.runtime.DisposableEffect(tv, state) {
                    tv.scrolls.add(state)
                    onDispose { tv.scrolls.remove(state) }
                }
            }
            androidx.compose.ui.Modifier
        },
    )


/** Largest QR code side that fits a TV screen together with its labels and the bottom bar; null on phones. */
@Composable
fun tvQrMaxSize(fraction: Float = 0.42f): androidx.compose.ui.unit.Dp? {
    LocalTv.current ?: return null
    val info = androidx.compose.ui.platform.LocalWindowInfo.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val h = with(density) { info.containerSize.height.toDp() }
    val side = if (h.value > 0f) h * fraction else 240.dp
    return side.coerceIn(160.dp, 300.dp)
}

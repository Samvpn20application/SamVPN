package dev.cluvex.zedsecure.core

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import dev.cluvex.zedsecure.R
import dev.cluvex.zedsecure.core.platform.LocaleManager
import dev.cluvex.zedsecure.data.settings.SettingsRepository
import dev.cluvex.zedsecure.ui.sam.SamSubs

/**
 * SamVPN home-screen widget: days and traffic left from the subscription, plus a connect / disconnect button.
 * Without a subscription it says so and the button opens the app.
 */
open class SamPlanWidgetProvider : AppWidgetProvider() {
    protected open val small: Boolean = false

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        push(ctx, mgr, ids, small)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_STOP) {
            runCatching {
                if (Ikev2Controller.isActive) Ikev2Controller.stop(ctx) else AndroidVpn.stop(ctx)
            }
            refresh(ctx)
        }
    }

    companion object {
        private const val ACTION_STOP = "com.samvpn.app.widget.SAM_STOP"
        private const val REQ_BUTTON = 201
        private const val REQ_OPEN = 202

        @Volatile private var lastKey: String? = null
        @Volatile private var lastSmallKey: String? = null
        @Volatile private var lookupKey: String? = null

        /** Cached exit IP/country; starts one background lookup per tunnel session when missing. */
        private fun exitInfo(): dev.cluvex.zedsecure.data.net.NetworkInfo? {
            val info = dev.cluvex.zedsecure.data.net.NetworkInfoRepository.lastExitInfo()
            val key = dev.cluvex.zedsecure.data.net.NetworkInfoRepository.currentExitKey()
            if (info == null && lookupKey != key) {
                lookupKey = key
                Thread({
                    runCatching {
                        kotlinx.coroutines.runBlocking {
                            kotlinx.coroutines.withTimeoutOrNull(20_000) { dev.cluvex.zedsecure.data.net.NetworkInfoRepository().fetchInfo() }
                        }
                    }
                }, "sam-widget-exit").start()
            }
            return info
        }

        private fun flagOf(code: String?): String {
            val cc = code?.trim()?.uppercase()?.takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } } ?: return ""
            return cc.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
        }

        private fun rate(bps: Long): String = dev.cluvex.zedsecure.ui.format.formatRate(bps).let { (n, u) -> "$n $u" }

        fun refresh(ctx: Context) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(ctx) ?: return
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, SamPlanWidgetProvider::class.java))
                val smallIds = mgr.getAppWidgetIds(ComponentName(ctx, SamPlanSmallWidgetProvider::class.java))
                if (ids.isEmpty() && smallIds.isEmpty()) return
                val key = stateKey(ctx)
                if (ids.isNotEmpty() && key != lastKey) push(ctx, mgr, ids, false)
                if (smallIds.isNotEmpty()) {
                    val connected = VpnManager.status.value.state == dev.cluvex.zedsecure.domain.model.ConnectionState.Connected
                    val exit = if (connected) exitInfo() else null
                    val sk = key + "|" + (if (connected) "${android.os.SystemClock.elapsedRealtime() / 3_000L}|${exit?.ipv4 ?: exit?.ipv6}" else "")
                    if (sk != lastSmallKey) {
                        lastSmallKey = sk
                        push(ctx, mgr, smallIds, true)
                    }
                }
            }
        }

        private fun stateKey(ctx: Context): String {
            val state = VpnManager.status.value.state
            val sub = subscription(ctx)
            return listOf(state.isActive, state.isTransitioning, sub?.id, sub?.expireAt, sub?.total, sub?.used,
                System.currentTimeMillis() / 3_600_000L).joinToString("|")
        }

        private fun subscription(ctx: Context) = runCatching {
            val repo = (ctx.applicationContext as dev.cluvex.zedsecure.ZedSecureApp).container.configRepository
            val all = repo.subscriptions.value
            val active = repo.activeProfile()?.let { p ->
                p.subscriptionId.ifBlank { p.autoSelectSettings()?.subscriptionId.orEmpty() }
                    .takeIf { it.isNotBlank() }
                    ?.let { id -> all.firstOrNull { it.id == id } }
            }
            SamSubs.pick(active, all)?.takeIf { with(SamSubs) { it.hasInfo() } }
        }.getOrNull()

        private fun push(ctx: Context, mgr: AppWidgetManager, ids: IntArray, small: Boolean) {
            runCatching {
                if (!small) lastKey = stateKey(ctx)
                val views = render(ctx, small)
                ids.forEach { mgr.updateAppWidget(it, views) }
            }
        }

        private fun render(app: Context, small: Boolean): RemoteViews {
            val ctx = runCatching { LocaleManager.wrap(app, SettingsRepository.readLanguageTag(app)) }.getOrDefault(app)
            val v = RemoteViews(app.packageName, if (small) R.layout.widget_sam_plan_small else R.layout.widget_sam_plan)
            val state = VpnManager.status.value.state
            val on = state.isActive || state.isTransitioning
            v.setTextViewText(R.id.sam_state, ctx.getString(if (state == dev.cluvex.zedsecure.domain.model.ConnectionState.Connected) R.string.sam_widget_connected else R.string.sam_widget_off))
            val sub = subscription(app)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open = PendingIntent.getActivity(
                app, REQ_OPEN,
                (app.packageManager.getLaunchIntentForPackage(app.packageName) ?: Intent()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                flags,
            )
            v.setOnClickPendingIntent(R.id.sam_root, open)
            if (sub == null) {
                v.setTextViewText(R.id.sam_days, ctx.getString(R.string.sam_widget_nosub))
                v.setTextViewText(R.id.sam_traffic, ctx.getString(R.string.sam_widget_nosub_hint))
            } else {
                val plan = SamSubs.plan(sub)
                val days = when {
                    plan.expired -> ctx.getString(R.string.sam_widget_expired)
                    plan.daysLeft != null -> ctx.getString(R.string.sam_widget_days, plan.daysLeft.toString())
                    else -> ""
                }
                val traffic = when {
                    plan.remainingBytes != null -> ctx.getString(R.string.sam_widget_gb, "\u2066" + SamSubs.bytes(plan.remainingBytes ?: 0L) + "\u2069")
                    sub.total == null -> ctx.getString(R.string.sam_widget_unlimited)
                    else -> ""
                }
                v.setTextViewText(R.id.sam_days, days.ifBlank { traffic })
                v.setTextViewText(R.id.sam_traffic, if (days.isBlank()) "" else if (small && traffic.isNotBlank()) "· $traffic" else traffic)
                v.setTextColor(R.id.sam_days, if (plan.critical) 0xFFFF6B6B.toInt() else if (plan.warn) 0xFFFFC14D.toInt() else 0xFFFFFFFF.toInt())
            }
            if (small) {
                val s = VpnManager.status.value
                val connected = state == dev.cluvex.zedsecure.domain.model.ConnectionState.Connected
                val profile = runCatching { (app.applicationContext as dev.cluvex.zedsecure.ZedSecureApp).container.configRepository.activeProfile() }.getOrNull()
                val exit = if (connected) exitInfo() else null
                v.setTextViewText(R.id.sam_state, if (connected) "● متصل" else if (state.isTransitioning) "● در حال اتصال" else "● قطع")
                v.setTextColor(R.id.sam_state, if (connected) 0xFF22A060.toInt() else if (state.isTransitioning) 0xFFFFC14D.toInt() else 0xFF9AA0A6.toInt())
                val cc = exit?.countryCode ?: profile?.let { dev.cluvex.zedsecure.domain.config.ProfileCountry.of(it) }
                val place = exit?.country ?: profile?.name.orEmpty()
                v.setTextViewText(R.id.sam_loc, (flagOf(cc) + " " + place).trim())
                val ip = exit?.ipv4 ?: exit?.ipv6
                v.setTextViewText(
                    R.id.sam_net,
                    if (connected) "\u2066" + listOfNotNull(ip, "↓ ${rate(s.downloadBps)}  ↑ ${rate(s.uploadBps)}").joinToString(" · ") + "\u2069" else "برای اتصال دکمه را بزنید",
                )
            }
            v.setTextViewText(R.id.sam_button, if (small) "⏻" else ctx.getString(if (on) R.string.sam_widget_disconnect else R.string.sam_widget_connect))
            v.setInt(R.id.sam_button, "setBackgroundResource", if (on) R.drawable.sam_widget_btn_off else R.drawable.sam_widget_btn_on)
            v.setTextColor(R.id.sam_button, if (on) 0xFFFFFFFF.toInt() else 0xFF15170B.toInt())
            v.setOnClickPendingIntent(R.id.sam_button, if (on) stopAction(app) else connectAction(app))
            return v
        }

        private fun stopAction(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
            ctx, REQ_BUTTON,
            Intent(ctx, SamPlanWidgetProvider::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun connectAction(ctx: Context): PendingIntent {
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val inPlace = runCatching {
                val profile = (ctx.applicationContext as dev.cluvex.zedsecure.ZedSecureApp).container.configRepository.activeProfile()
                profile != null && !profile.isSystemIkev2 && VpnConsent.granted(ctx)
            }.getOrDefault(false)
            if (!inPlace) return PendingIntent.getActivity(ctx, REQ_BUTTON, LocalSecrets.connectIntent(ctx), flags)
            val start = Intent(ctx, ZedVpnService::class.java).putExtra(VpnManager.EXTRA_COMMAND, VpnManager.CMD_START_ACTIVE)
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(ctx, REQ_BUTTON, start, flags)
            } else {
                PendingIntent.getService(ctx, REQ_BUTTON, start, flags)
            }
        }
    }
}

/** 2×1 variant: days · GB and a round connect button. */
class SamPlanSmallWidgetProvider : SamPlanWidgetProvider() {
    override val small: Boolean = true
}

package dev.cluvex.zedsecure.core

import android.content.Context
import android.os.SystemClock
import dev.cluvex.zedsecure.ui.sam.SamUsage

/**
 * SamVPN «آمار مصرف»: adds the tunnel's own traffic counters to today's total in the app's small prefs
 * (same file the UI reads through Platform.samPref). Buffered in memory and written every 30 s and on disconnect.
 */
object SamUsageStore {
    private const val PREFS = "samvpn_extra"
    private const val FLUSH_MS = 30_000L

    private var pendingDown = 0L
    private var pendingUp = 0L
    private var lastFlush = 0L

    @Synchronized
    fun record(ctx: Context, down: Long, up: Long) {
        if (down <= 0L && up <= 0L) return
        pendingDown += down.coerceAtLeast(0L)
        pendingUp += up.coerceAtLeast(0L)
        val now = SystemClock.elapsedRealtime()
        if (now - lastFlush >= FLUSH_MS) flush(ctx)
    }

    @Synchronized
    fun flush(ctx: Context) {
        lastFlush = SystemClock.elapsedRealtime()
        if (pendingDown == 0L && pendingUp == 0L) return
        runCatching {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val millis = System.currentTimeMillis()
            val day = SamUsage.epochDay(millis, java.util.TimeZone.getDefault().getOffset(millis).toLong())
            val next = SamUsage.add(prefs.getString(SamUsage.KEY, null), day, pendingDown, pendingUp)
            prefs.edit().putString(SamUsage.KEY, next).apply()
            pendingDown = 0L
            pendingUp = 0L
        }
    }
}

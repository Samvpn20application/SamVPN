package dev.cluvex.zedsecure.ui.sam

/**
 * SamVPN «آمار مصرف»: per-day download/upload totals, stored as one string in the app's small prefs
 * (key [KEY], "epochDay:down:up;…", local calendar days). The VPN service adds to it from its own traffic
 * counters; the usage page reads it. Only the last [KEEP_DAYS] days are kept.
 */
object SamUsage {
    const val KEY = "sam_usage_days"
    const val KEEP_DAYS = 62

    data class Day(val day: Long, val down: Long, val up: Long) {
        val total: Long get() = down + up
    }

    fun epochDay(millis: Long, utcOffsetMillis: Long): Long = (millis + utcOffsetMillis).floorDiv(86_400_000L)

    fun parse(raw: String?): Map<Long, Day> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = HashMap<Long, Day>()
        raw.split(';').forEach { part ->
            val f = part.trim().split(':')
            if (f.size != 3) return@forEach
            val d = f[0].toLongOrNull() ?: return@forEach
            val down = f[1].toLongOrNull()?.coerceAtLeast(0L) ?: return@forEach
            val up = f[2].toLongOrNull()?.coerceAtLeast(0L) ?: return@forEach
            out[d] = Day(d, down, up)
        }
        return out
    }

    fun encode(days: Map<Long, Day>): String {
        val newest = days.keys.maxOrNull() ?: return ""
        return days.values
            .filter { it.day > newest - KEEP_DAYS }
            .sortedBy { it.day }
            .joinToString(";") { "${it.day}:${it.down}:${it.up}" }
    }

    fun add(raw: String?, day: Long, down: Long, up: Long): String {
        val days = parse(raw).toMutableMap()
        val prev = days[day]
        days[day] = Day(day, (prev?.down ?: 0L) + down.coerceAtLeast(0L), (prev?.up ?: 0L) + up.coerceAtLeast(0L))
        return encode(days)
    }

    /** The last [count] days ending today, oldest first; days without traffic are zero. */
    fun window(days: Map<Long, Day>, today: Long, count: Int): List<Day> =
        (count - 1 downTo 0).map { back -> (today - back).let { d -> days[d] ?: Day(d, 0L, 0L) } }

    /** Proleptic Gregorian date of an epoch day (1970-01-01 = 0). */
    fun gregorian(epochDay: Long): Triple<Int, Int, Int> {
        val z = epochDay + 719468
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        return Triple((if (m <= 2) y + 1 else y).toInt(), m.toInt(), d.toInt())
    }

    /** Solar Hijri (Jalali) date of an epoch day, for Persian labels. */
    fun jalali(epochDay: Long): Triple<Int, Int, Int> {
        val (gy, gm, gd) = gregorian(epochDay)
        val gDaysInMonth = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 + gd + gDaysInMonth[gm - 1]
        var jy = -1595 + 33 * (days / 12053)
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm = if (days < 186) 1 + days / 31 else 7 + (days - 186) / 30
        val jd = 1 + if (days < 186) days % 31 else (days - 186) % 30
        return Triple(jy, jm, jd)
    }
}

package com.audiobookdownloader

internal enum class TripStatus { READY, QUEUED, MISSING, BLOCKED }
internal data class TripChapter(val durationMs: Long, val status: TripStatus)
internal data class TripPlan(
    val missing: List<Int> = emptyList(),
    val offlineMs: Long = 0,
    val plannedMs: Long = 0,
    val queued: Int = 0,
    val blockedAt: Int? = null,
    val unknownTime: Boolean = false
)

internal fun planTrip(rows: List<TripChapter>, index: Int, positionMs: Long, speed: Float, minutes: Int?): TripPlan {
    if (index !in rows.indices || !speed.isFinite() || speed <= 0f) return TripPlan()
    val rate = speed.toDouble()
    val target = minutes?.let { it * 60_000L * rate }
    val missing = mutableListOf<Int>()
    var media = 0L
    var offline = 0L
    var continuous = true
    var queued = 0
    var blocked: Int? = null
    var unknown = false
    for (i in index..rows.lastIndex) {
        if (target != null && media >= target) break
        val row = rows[i]
        val offset = if (i == index) positionMs.coerceAtLeast(0L) else 0L
        if (row.durationMs > 0 && offset >= row.durationMs) continue
        when (row.status) {
            TripStatus.BLOCKED -> { blocked = i; break }
            TripStatus.QUEUED -> queued++
            TripStatus.MISSING -> missing.add(i)
            TripStatus.READY -> Unit
        }
        continuous = continuous && row.status == TripStatus.READY && row.durationMs > 0
        if (row.durationMs <= 0) {
            unknown = true
            if (target != null) break
        } else {
            media += row.durationMs - offset
            if (continuous) offline = media
        }
    }
    return TripPlan(missing, (offline / rate).toLong(), (media / rate).toLong(), queued, blocked, unknown)
}

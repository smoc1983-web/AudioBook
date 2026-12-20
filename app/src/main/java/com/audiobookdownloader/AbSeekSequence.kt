package com.audiobookdownloader

/** Serialize native seeks. The displayed position follows the last requested point. */
internal class AbSeekSequence {
    private var sent: Int? = null
    var pending: Int? = null
        private set

    fun relative(current: Int, delta: Int, duration: Int): Int =
        ((pending ?: current).toLong() + delta).coerceIn(
            0L, (duration.takeIf { it > 0 } ?: Int.MAX_VALUE).toLong()
        ).toInt()

    fun start(target: Int): Int? {
        pending = target
        if (sent != null) return null
        sent = target
        return target
    }

    fun complete(): Int? {
        val next = pending?.takeIf { it != sent }
        reset()
        return next?.let(::start)
    }

    fun reset() {
        sent = null
        pending = null
    }
}

internal fun bufferAheadPercent(duration: Int, position: Int, percent: Int): Int? =
    percent.takeIf { duration > 0 && it in 1..100 && duration.toLong() * it > position * 100L }

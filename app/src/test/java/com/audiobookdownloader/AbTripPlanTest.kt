package com.audiobookdownloader

import org.junit.Assert.*
import org.junit.Test

class AbTripPlanTest {
    private val minute = 60_000L
    private fun chapter(minutes: Int, status: TripStatus = TripStatus.MISSING) =
        TripChapter(minutes * minute, status)
    private val chapters = List(8) { chapter(30) }

    @Test fun exactBoundaryAndSpeedFromMidChapter() {
        assertEquals(listOf(2, 3), planTrip(chapters, 2, 0, 1f, 60).missing)
        assertEquals(listOf(2, 3, 4, 5), planTrip(chapters, 2, 10 * minute, 1.5f, 60).missing)
        assertEquals(listOf(2, 3, 4, 5), planTrip(chapters, 2, 0, 1f, 120).missing)
        assertEquals(listOf(2), planTrip(chapters, 2, 0, 0.5f, 60).missing)
    }

    @Test fun queuedAndReadyChaptersCountOnceButOnlyThePrefixIsAvailableNow() {
        val rows = listOf(chapter(20, TripStatus.READY), chapter(15, TripStatus.QUEUED),
            chapter(10, TripStatus.READY), chapter(30))
        val plan = planTrip(rows, 0, 5 * minute, 1.5f, null)
        assertEquals(listOf(3), plan.missing)
        assertEquals(10 * minute, plan.offlineMs)
        assertEquals(1, plan.queued)
        assertEquals(70 * minute / 1.5, plan.plannedMs.toDouble(), 1.0)
    }

    @Test fun unknownLengthStopsTimedPlanButEndOfBookNeedsNoEstimate() {
        val rows = listOf(chapter(0), chapter(30))
        val timed = planTrip(rows, 0, 0, 1f, 60)
        assertTrue(timed.unknownTime)
        assertEquals(listOf(0), timed.missing)
        assertEquals(listOf(0, 1), planTrip(rows, 0, 0, 1f, null).missing)
    }

    @Test fun unsupportedStreamBlocksContinuityWithoutSkippingAhead() {
        val rows = listOf(chapter(10), chapter(15, TripStatus.BLOCKED), chapter(40))
        val plan = planTrip(rows, 0, 0, 1f, null)
        assertEquals(listOf(0), plan.missing)
        assertEquals(1, plan.blockedAt)
        assertEquals(0L, plan.offlineMs)
    }

    @Test fun staleSelectionOrFinishedChapterDoesNotRestartBook() {
        assertTrue(planTrip(chapters, -1, 0, 1f, 60).missing.isEmpty())
        assertTrue(planTrip(chapters, 7, 31 * minute, 1f, 60).missing.isEmpty())
        assertEquals(listOf(7), planTrip(chapters, 6, 30 * minute, 1f, null).missing)
    }
}

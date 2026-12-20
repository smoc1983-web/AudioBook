package com.audiobookdownloader

import org.junit.Assert.*
import org.junit.Test

class AbSeekSequenceTest {
    private val seek = AbSeekSequence()
    @Test fun firstSeekStartsNowAndRapidClicksCombineUntilNativeCompletion() {
        assertEquals(12000, seek.start(12000))
        repeat(9) {
            val target = seek.relative(2000, 10000, 200000)
            assertNull(seek.start(target))
        }
        assertEquals(102000, seek.pending)
        assertEquals(102000, seek.complete())
        assertNull(seek.complete())
        assertNull(seek.pending)
    }

    @Test fun absoluteBookmarkSupersedesQueueAndChapterChangeDropsIt() {
        seek.start(25000)
        seek.start(45000)
        seek.start(7654)
        assertEquals(7654, seek.complete())
        seek.start(1234)
        seek.reset()
        assertNull(seek.complete())
        assertNull(seek.pending)
    }

    @Test fun directionChangeAndRepeatedDestinationDoNotStartDuplicateSeek() {
        seek.start(15000)
        seek.start(seek.relative(100, 10000, 20000))
        assertEquals(20000, seek.pending)
        seek.start(seek.relative(100, -5000, 20000))
        assertNull(seek.complete())
        assertEquals(0, seek.relative(100, -5000, 20000))
    }

    @Test fun hideBufferWithoutReliableDurationOrWhenBehindPlayhead() {
        assertNull(bufferAheadPercent(0, 0, 50))
        assertNull(bufferAheadPercent(5000, 3000, 60))
        assertNull(bufferAheadPercent(5000, 0, -1))
        assertEquals(75, bufferAheadPercent(5000, 1500, 75))
        assertNull(bufferAheadPercent(Int.MAX_VALUE, Int.MAX_VALUE - 1, 84))
    }
}

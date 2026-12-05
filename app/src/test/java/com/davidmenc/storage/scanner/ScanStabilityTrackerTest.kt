package com.davidmenc.storage.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanStabilityTrackerTest {

    @Test
    fun confirmsAfterTwoMatchingObservations() {
        val tracker = ScanStabilityTracker(requiredMatches = 2, windowSize = 4, maxAgeMs = 1_500L)

        assertNull(tracker.record("C280622", nowMs = 100L))
        assertEquals("C280622", tracker.record("C280622", nowMs = 300L))
    }

    @Test
    fun ignoresSingleTransientMisreadBetweenGoodFrames() {
        val tracker = ScanStabilityTracker(requiredMatches = 2, windowSize = 4, maxAgeMs = 1_500L)

        assertNull(tracker.record("C280622", nowMs = 100L))
        assertNull(tracker.record("C280628", nowMs = 250L))
        assertEquals("C280622", tracker.record("C280622", nowMs = 400L))
    }

    @Test
    fun expiresStaleObservations() {
        val tracker = ScanStabilityTracker(requiredMatches = 2, windowSize = 4, maxAgeMs = 1_000L)

        assertNull(tracker.record("C280622", nowMs = 100L))
        assertNull(tracker.record("C280622", nowMs = 1_500L))
        assertEquals("C280622", tracker.record("C280622", nowMs = 1_700L))
    }

    @Test
    fun resetClearsHistory() {
        val tracker = ScanStabilityTracker(requiredMatches = 2)

        assertNull(tracker.record("C280622", nowMs = 100L))
        tracker.reset()
        assertNull(tracker.record("C280622", nowMs = 200L))
        assertEquals("C280622", tracker.record("C280622", nowMs = 350L))
    }
}

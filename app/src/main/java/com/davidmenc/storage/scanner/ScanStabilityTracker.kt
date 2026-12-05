package com.davidmenc.storage.scanner

/**
 * Smooths live OCR detections so a transient single-frame misread does not lock in.
 * Confirms a code once it has been observed [requiredMatches] times within the recent
 * [windowSize] frames and [maxAgeMs] time window.
 */
class ScanStabilityTracker(
    private val requiredMatches: Int = 2,
    private val windowSize: Int = 4,
    private val maxAgeMs: Long = 1_500L,
) {
    private data class Observation(
        val code: String,
        val timestampMs: Long,
    )

    private val recent = ArrayDeque<Observation>()

    /**
     * Records a new frame's detected [code] (or null if none found) at [nowMs].
     * Returns the confirmed code once stability threshold is met, or null otherwise.
     */
    fun record(code: String?, nowMs: Long): String? {
        while (recent.isNotEmpty() && nowMs - recent.first().timestampMs > maxAgeMs) {
            recent.removeFirst()
        }

        if (code == null) {
            return null
        }

        recent.addLast(Observation(code = code, timestampMs = nowMs))
        while (recent.size > windowSize) {
            recent.removeFirst()
        }

        val matches = recent.count { it.code == code }
        return if (matches >= requiredMatches) code else null
    }

    fun reset() {
        recent.clear()
    }
}

package com.davidmenc.storage.scanner

import kotlin.math.abs
import kotlin.math.max

/**
 * Axis-aligned bounding box in upright image coordinates.
 */
data class TextBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val height: Float get() = (bottom - top).coerceAtLeast(1f)

    fun intersects(other: TextBounds): Boolean {
        return left <= other.right &&
            right >= other.left &&
            top <= other.bottom &&
            bottom >= other.top
    }
}

/**
 * A single OCR text line with optional bounding box.
 */
data class RecognizedLine(
    val text: String,
    val bounds: TextBounds? = null,
)

/**
 * Result of extracting a C-code from OCR output.
 */
data class ExtractionResult(
    val code: String,
    val rowIndex: Int,
    val isExactSecondLine: Boolean,
    val bounds: TextBounds? = null,
)

/**
 * Extracts LCSC-style C-codes (`C` followed by 4 to 10 digits) from OCR lines,
 * prioritizing the 2nd visual line of the label.
 */
object CCodeExtractor {

    private val exactLineRegex = Regex("^C\\s?(\\d{4,10})$", RegexOption.IGNORE_CASE)
    private val linePrefixRegex = Regex("^C(\\d{4,10})\\s+.*$", RegexOption.IGNORE_CASE)
    private val standaloneTokenRegex = Regex(
        "(?<![A-Za-z0-9:/-])C(\\d{4,10})(?![A-Za-z0-9-])",
        RegexOption.IGNORE_CASE,
    )
    private val ignoredMetadataRegex = Regex(
        "\\b(MFR|P/N|CUSTOMER|LCSC|QTY)\\b",
        RegexOption.IGNORE_CASE,
    )

    private data class Candidate(
        val code: String,
        val rowIndex: Int,
        val colIndex: Int,
        val tier: Int,
        val bounds: TextBounds?,
    )

    /**
     * Extracts the best matching C-code from [lines].
     *
     * When [regionOfInterest] is provided and lines contain bounds, only lines intersecting
     * the region are considered so adjacent labels outside the viewfinder are ignored.
     */
    fun extract(
        lines: List<RecognizedLine>,
        regionOfInterest: TextBounds? = null,
    ): ExtractionResult? {
        val nonBlankLines = lines.filter { it.text.isNotBlank() }
        if (nonBlankLines.isEmpty()) return null

        val filteredLines = if (regionOfInterest != null && nonBlankLines.any { it.bounds != null }) {
            nonBlankLines.filter { line ->
                val b = line.bounds ?: return@filter false
                b.intersects(regionOfInterest)
            }
        } else {
            nonBlankLines
        }

        if (filteredLines.isEmpty()) return null

        val visualRows = groupIntoVisualRows(filteredLines)
        val candidates = mutableListOf<Candidate>()

        visualRows.forEachIndexed { rowIndex, row ->
            row.forEachIndexed { colIndex, line ->
                val trimmed = line.text.trim()

                val exactMatch = exactLineRegex.matchEntire(trimmed)
                if (exactMatch != null) {
                    val code = "C${exactMatch.groupValues[1]}"
                    val tier = when {
                        rowIndex == 1 && colIndex == 0 -> 0
                        rowIndex == 1 -> 1
                        rowIndex == 0 || rowIndex == 2 -> 3
                        else -> 4
                    }
                    candidates += Candidate(code, rowIndex, colIndex, tier, line.bounds)
                    return@forEachIndexed
                }

                val prefixMatch = linePrefixRegex.matchEntire(trimmed)
                if (prefixMatch != null && rowIndex == 1 && colIndex == 0) {
                    val code = "C${prefixMatch.groupValues[1]}"
                    candidates += Candidate(code, rowIndex, colIndex, tier = 2, line.bounds)
                    return@forEachIndexed
                }

                if (!ignoredMetadataRegex.containsMatchIn(trimmed)) {
                    val tokenMatch = standaloneTokenRegex.find(trimmed)
                    if (tokenMatch != null) {
                        val code = "C${tokenMatch.groupValues[1]}"
                        val tier = if (rowIndex == 1) 5 else 6
                        candidates += Candidate(code, rowIndex, colIndex, tier, line.bounds)
                    }
                }
            }
        }

        val best = candidates.minWithOrNull(
            compareBy<Candidate>(
                { it.tier },
                { abs(it.rowIndex - 1) },
                { it.rowIndex },
                { it.colIndex },
            ),
        ) ?: return null

        return ExtractionResult(
            code = best.code,
            rowIndex = best.rowIndex,
            isExactSecondLine = best.rowIndex == 1 && best.tier <= 1,
            bounds = best.bounds,
        )
    }

    internal fun groupIntoVisualRows(lines: List<RecognizedLine>): List<List<RecognizedLine>> {
        val hasBounds = lines.all { it.bounds != null }
        if (!hasBounds) {
            return lines.map { listOf(it) }
        }

        val sorted = lines.sortedWith(
            compareBy<RecognizedLine>({ it.bounds!!.top }, { it.bounds!!.left }),
        )

        val rows = mutableListOf<MutableList<RecognizedLine>>()

        for (line in sorted) {
            val lineBounds = line.bounds!!
            val matchingRow = rows.firstOrNull { row ->
                val avgCenterY = row.map { it.bounds!!.centerY }.average().toFloat()
                val avgHeight = row.map { it.bounds!!.height }.average().toFloat()
                val tolerance = max(avgHeight, lineBounds.height) * 0.55f
                abs(lineBounds.centerY - avgCenterY) <= tolerance
            }

            if (matchingRow != null) {
                matchingRow += line
            } else {
                rows += mutableListOf(line)
            }
        }

        return rows.map { row ->
            row.sortedBy { it.bounds!!.left }
        }
    }
}

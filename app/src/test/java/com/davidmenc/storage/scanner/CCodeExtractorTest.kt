package com.davidmenc.storage.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CCodeExtractorTest {

    @Test
    fun extractsExactSecondLineFromLcscLabelWithBounds() {
        // Mirrors the actual LCSC label layout:
        // Row 0: 156-A04-19 (left)   QTY: 10 (right)
        // Row 1: C280622
        // Row 2: MFR P/N:SCD0504T-221K-N   SMD,5.8x5.
        val lines = listOf(
            RecognizedLine("QTY: 10", TextBounds(680f, 95f, 920f, 155f)),
            RecognizedLine("156-A04-19", TextBounds(100f, 100f, 400f, 160f)),
            RecognizedLine("C280622", TextBounds(100f, 180f, 320f, 235f)),
            RecognizedLine("MFR P/N:SCD0504T-221K-N", TextBounds(100f, 260f, 620f, 310f)),
            RecognizedLine("SMD,5.8x5.", TextBounds(650f, 255f, 910f, 305f)),
            RecognizedLine("Customer No:-", TextBounds(100f, 330f, 420f, 380f)),
            RecognizedLine("SO2004020063", TextBounds(100f, 620f, 420f, 670f)),
            RecognizedLine("LCSC.COM", TextBounds(650f, 680f, 910f, 730f)),
        )

        val result = CCodeExtractor.extract(lines)
        assertNotNull(result)
        assertEquals("C280622", result!!.code)
        assertEquals(1, result.rowIndex)
        assertTrue(result.isExactSecondLine)
    }

    @Test
    fun prioritizesSecondLineEvenIfAnotherCodeAppearsLater() {
        val lines = listOf(
            RecognizedLine("156-A04-19", TextBounds(100f, 100f, 400f, 150f)),
            RecognizedLine("C280622", TextBounds(100f, 170f, 300f, 220f)),
            RecognizedLine("MFR P/N: C99999", TextBounds(100f, 240f, 500f, 290f)),
            RecognizedLine("C1234567", TextBounds(100f, 350f, 300f, 400f)),
        )

        val result = CCodeExtractor.extract(lines)
        assertNotNull(result)
        assertEquals("C280622", result!!.code)
        assertTrue(result.isExactSecondLine)
    }

    @Test
    fun acceptsFourToTenDigitsAndRejectsOutOfRange() {
        val fourDigits = CCodeExtractor.extract(
            listOf(RecognizedLine("156-A04-19"), RecognizedLine("C1234")),
        )
        assertEquals("C1234", fourDigits?.code)

        val tenDigits = CCodeExtractor.extract(
            listOf(RecognizedLine("156-A04-19"), RecognizedLine("C1234567890")),
        )
        assertEquals("C1234567890", tenDigits?.code)

        val threeDigits = CCodeExtractor.extract(
            listOf(RecognizedLine("156-A04-19"), RecognizedLine("C123")),
        )
        assertNull(threeDigits)

        val elevenDigits = CCodeExtractor.extract(
            listOf(RecognizedLine("156-A04-19"), RecognizedLine("C12345678901")),
        )
        assertNull(elevenDigits)
    }

    @Test
    fun handlesLowercaseAndSingleOcrSpaceAfterC() {
        val lines = listOf(
            RecognizedLine("156-A04-19"),
            RecognizedLine("c 280622"),
        )

        val result = CCodeExtractor.extract(lines)
        assertNotNull(result)
        assertEquals("C280622", result!!.code)
    }

    @Test
    fun ignoresMfrPartNumbersContainingCAndDigits() {
        val lines = listOf(
            RecognizedLine("156-A04-19"),
            RecognizedLine("MFR P/N:C0805C104K"),
            RecognizedLine("MFR P/N: C12345"),
            RecognizedLine("RC0402FR-0710KL"),
        )

        assertNull(CCodeExtractor.extract(lines))
    }

    @Test
    fun ignoresLabelsOutsideRegionOfInterest() {
        val roi = TextBounds(left = 50f, top = 150f, right = 950f, bottom = 750f)
        val lines = listOf(
            // Adjacent bag outside ROI at top
            RecognizedLine("C111111", TextBounds(100f, 20f, 300f, 80f)),
            // Target label inside ROI
            RecognizedLine("156-A04-19", TextBounds(100f, 200f, 400f, 250f)),
            RecognizedLine("C280622", TextBounds(100f, 280f, 320f, 330f)),
        )

        val result = CCodeExtractor.extract(lines, regionOfInterest = roi)
        assertNotNull(result)
        assertEquals("C280622", result!!.code)
        assertTrue(result.isExactSecondLine)
    }

    @Test
    fun extractsWhenZoomedDirectlyOntoCode() {
        val lines = listOf(
            RecognizedLine("C280622", TextBounds(120f, 300f, 450f, 380f)),
        )

        val result = CCodeExtractor.extract(lines)
        assertNotNull(result)
        assertEquals("C280622", result!!.code)
    }
}

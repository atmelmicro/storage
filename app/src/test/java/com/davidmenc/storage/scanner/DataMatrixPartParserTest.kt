package com.davidmenc.storage.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DataMatrixPartParserTest {

    private val rs = DataMatrixPartParser.RS
    private val gs = DataMatrixPartParser.GS
    private val eot = DataMatrixPartParser.EOT

    @Test
    fun parsesStandardMouserPayloadWithPField() {
        val payload = "[)>${rs}06${gs}K2672183714${gs}K0141${gs}PLTC3265EDHC#PBF${gs}Q11${gs}1K0699856974${gs}4LTH${gs}1VADI${rs}${eot}"

        val result = DataMatrixPartParser.parse(payload)
        assertNotNull(result)
        assertEquals("LTC3265EDHC#PBF", result!!.partNumber)
        assertEquals("P", result.fieldPrefix)
        assertEquals("11", result.quantity)
    }

    @Test
    fun parsesStandardMouserPayloadWith1PField() {
        val payload = "[)>${rs}06${gs}K2672183714${gs}14K014${gs}1PLTC3265EDHC#PBF${gs}Q11${gs}1K0699856974${gs}4LTH${rs}${eot}"

        val result = DataMatrixPartParser.parse(payload)
        assertNotNull(result)
        assertEquals("LTC3265EDHC#PBF", result!!.partNumber)
        assertEquals("1P", result.fieldPrefix)
        assertEquals("11", result.quantity)
    }

    @Test
    fun prioritizes1POverPOnDigikeyPayload() {
        val payload = "[)>${rs}06${gs}P296-1234-1-ND${gs}1PLTC3265EDHC#PBF${gs}K12345${gs}Q100${gs}4LUS${rs}${eot}"

        val result = DataMatrixPartParser.parse(payload)
        assertNotNull(result)
        assertEquals("LTC3265EDHC#PBF", result!!.partNumber)
        assertEquals("1P", result.fieldPrefix)
        assertEquals("100", result.quantity)
    }

    @Test
    fun skipsEmpty1PAndFallsBackToP() {
        val payload = "[)>${rs}06${gs}1P${gs}PSTM32F405RGT6${gs}Q5${rs}${eot}"

        val result = DataMatrixPartParser.parse(payload)
        assertNotNull(result)
        assertEquals("STM32F405RGT6", result!!.partNumber)
        assertEquals("P", result.fieldPrefix)
    }

    @Test
    fun fallsBackTo30PWhenNo1POrPPresent() {
        val payload = "[)>${rs}06${gs}K12345${gs}30P584-LTC3265EDHC#PBF${gs}Q10${rs}${eot}"

        val result = DataMatrixPartParser.parse(payload)
        assertNotNull(result)
        assertEquals("584-LTC3265EDHC#PBF", result!!.partNumber)
        assertEquals("30P", result.fieldPrefix)
    }

    @Test
    fun doesNotMistake2PRevisionForPartNumber() {
        val payload = "[)>${rs}06${gs}K12345${gs}2PREV-B${gs}Q10${rs}${eot}"

        assertNull(DataMatrixPartParser.parse(payload))
    }

    @Test
    fun parsesLiteralEscapeSequenceTokens() {
        val payload = "[)><RS>06<GS>K2672183714<GS>1PLTC3265EDHC#PBF<GS>Q11<RS><EOT>"

        val result = DataMatrixPartParser.parse(payload)
        assertNotNull(result)
        assertEquals("LTC3265EDHC#PBF", result!!.partNumber)
        assertEquals("1P", result.fieldPrefix)
    }

    @Test
    fun parsesStrippedSeparatorMouserExample() {
        val payload = "[)>06K2672183714K0141PLTC3265EDHC#PBFQ111K0699856974LTH1V"

        val result = DataMatrixPartParser.parse(payload)
        assertNotNull(result)
        assertEquals("LTC3265EDHC#PBF", result!!.partNumber)
        assertEquals("11", result.quantity)
    }

    @Test
    fun parsesStrippedSeparatorPayloadWithPBeforeQuantity() {
        val payload = "[)>06K2672183714K0140PLTC3265EDHC#PBFQ111K0699856974"

        val result = DataMatrixPartParser.parse(payload)
        assertNotNull(result)
        assertEquals("LTC3265EDHC#PBF", result!!.partNumber)
        assertEquals("P", result.fieldPrefix)
    }

    @Test
    fun returnsNullForUnrelatedBarcode() {
        assertNull(DataMatrixPartParser.parse("https://example.com/item/12345"))
        assertNull(DataMatrixPartParser.parse(""))
    }
}

package com.davidmenc.storage.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ComponentApiParsersTest {

    @Test
    fun parsesLcscInductorResponse() {
        val json = """
            {
              "code": 200,
              "msg": null,
              "result": {
                "productCode": "C280622",
                "productModel": "SCD0504T-221K-N",
                "title": "Chilisin SCD0504T-221K-N",
                "brandNameEn": "Chilisin",
                "catalogName": "Fixed Inductors",
                "encapStandard": "SMD",
                "productIntroEn": "350mA 220uH ±10% 1.57Ω Unshielded Inductor",
                "productDescEn": null,
                "pdfUrl": "https://datasheet.lcsc.com/datasheet/pdf/sample.pdf?productCode=C280622"
              },
              "ok": true
            }
        """.trimIndent()

        val details = ComponentApiParsers.parseLcscProductJson(json, "C280622")
        assertNotNull(details)
        assertEquals(ComponentSource.LCSC, details!!.source)
        assertEquals("SCD0504T-221K-N", details.manufacturerPartNumber)
        assertEquals("C280622", details.distributorPartNumber)
        assertEquals("Chilisin", details.manufacturer)
        assertEquals("Fixed Inductors", details.category)
        assertEquals("SMD", details.packageType)
        assertEquals("350mA 220uH ±10% 1.57Ω Unshielded Inductor", details.description)
        assertEquals(
            "https://datasheet.lcsc.com/datasheet/pdf/sample.pdf?productCode=C280622",
            details.datasheetUrl,
        )
    }

    @Test
    fun ignoresDashPackageAndNullResultOnLcsc() {
        val dashJson = """
            {
              "code": 200,
              "result": {
                "productCode": "C21058311",
                "productModel": "29901300",
                "brandNameEn": "Plazmo Industries",
                "catalogName": "Display Backlights",
                "encapStandard": "-",
                "productIntroEn": "Display Backlights RoHS"
              }
            }
        """.trimIndent()

        val details = ComponentApiParsers.parseLcscProductJson(dashJson, "C21058311")
        assertNotNull(details)
        assertNull(details!!.packageType)
        assertEquals("Plazmo Industries", details.manufacturer)

        val missingJson = """{"code": 200, "result": null}"""
        assertNull(ComponentApiParsers.parseLcscProductJson(missingJson, "C0000"))
    }

    @Test
    fun parsesMouserResponseAndSelectsExactPartMatch() {
        val json = """
            {
              "Errors": [],
              "SearchResults": {
                "NumberOfResult": 2,
                "Parts": [
                  {
                    "Manufacturer": "Analog Devices",
                    "ManufacturerPartNumber": "LTC3265EDHC#TRPBF",
                    "MouserPartNumber": "584-LTC3265EDHCTRPBF",
                    "Category": "Switching Voltage Regulators",
                    "Description": "Tape and reel variant",
                    "DataSheetUrl": "https://www.mouser.com/datasheet/tr.pdf"
                  },
                  {
                    "Manufacturer": "Analog Devices",
                    "ManufacturerPartNumber": "LTC3265EDHC#PBF",
                    "MouserPartNumber": "584-LTC3265EDHC#PBF",
                    "Category": "Switching Voltage Regulators",
                    "Description": "Low Noise Dual Supply with Boost & Inv Ch Pumps",
                    "DataSheetUrl": "https://www.mouser.com/datasheet/3/1014/1/3265fa.pdf",
                    "ProductDetailUrl": "https://cz.mouser.com/ProductDetail/Analog-Devices/LTC3265EDHCPBF"
                  }
                ]
              }
            }
        """.trimIndent()

        val details = ComponentApiParsers.parseMouserSearchJson(json, "LTC3265EDHC#PBF")
        assertNotNull(details)
        assertEquals(ComponentSource.MOUSER, details!!.source)
        assertEquals("LTC3265EDHC#PBF", details.manufacturerPartNumber)
        assertEquals("584-LTC3265EDHC#PBF", details.distributorPartNumber)
        assertEquals("Analog Devices", details.manufacturer)
        assertEquals("Switching Voltage Regulators", details.category)
        assertEquals("Low Noise Dual Supply with Boost & Inv Ch Pumps", details.description)
        assertEquals("https://www.mouser.com/datasheet/3/1014/1/3265fa.pdf", details.datasheetUrl)
    }

    @Test
    fun returnsNullForEmptyMouserResults() {
        val json = """{"Errors": [], "SearchResults": {"NumberOfResult": 0, "Parts": []}}"""
        assertNull(ComponentApiParsers.parseMouserSearchJson(json, "UNKNOWN-PART"))
    }

    @Test(expected = IllegalStateException::class)
    fun throwsWhenMouserReturnsApiError() {
        val json = """{"Errors": [{"Message": "Invalid unique identifier."}], "SearchResults": null}"""
        ComponentApiParsers.parseMouserSearchJson(json, "LTC3265EDHC#PBF")
    }
}

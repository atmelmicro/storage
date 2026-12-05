package com.davidmenc.storage.api

import org.json.JSONArray
import org.json.JSONObject

/**
 * Parses JSON payloads returned by LCSC and Mouser component lookup APIs.
 */
object ComponentApiParsers {

    fun parseLcscProductJson(json: String, scannedCode: String): ComponentDetails? {
        val root = JSONObject(json)
        if (root.has("code") && root.optInt("code", 200) != 200) {
            return null
        }

        val result = root.optJSONObject("result") ?: return null
        val productCode = result.optNonBlankString("productCode") ?: scannedCode
        val mfrPartNumber = result.optNonBlankString("productModel")
        val manufacturer = result.optNonBlankString("brandNameEn")
        val category = result.optNonBlankString("catalogName")
            ?: result.optNonBlankString("wmCatalogNameEn")
            ?: result.optNonBlankString("parentCatalogName")
        val rawPackage = result.optNonBlankString("encapStandard")
        val packageType = rawPackage?.takeUnless { it == "-" }
        val description = result.optNonBlankString("productIntroEn")
            ?: result.optNonBlankString("productDescEn")
            ?: result.optNonBlankString("title")
        val datasheetUrl = result.optNonBlankString("pdfUrl")
            ?: result.optNonBlankString("pdfLinkUrl")

        if (mfrPartNumber == null && manufacturer == null && description == null) {
            return null
        }

        return ComponentDetails(
            source = ComponentSource.LCSC,
            scannedCode = scannedCode,
            manufacturerPartNumber = mfrPartNumber,
            distributorPartNumber = productCode,
            manufacturer = manufacturer,
            category = category,
            packageType = packageType,
            description = description,
            datasheetUrl = datasheetUrl,
            productUrl = "https://www.lcsc.com/product-detail/$productCode.html",
        )
    }

    /**
     * Parses a Mouser Search API v1 response.
     * Throws [IllegalStateException] if the Mouser response reports API errors.
     */
    fun parseMouserSearchJson(json: String, scannedPartNumber: String): ComponentDetails? {
        val root = JSONObject(json)

        val errors = root.optJSONArray("Errors")
        if (errors != null && errors.length() > 0) {
            val firstError = errors.optJSONObject(0)?.optNonBlankString("Message")
                ?: "Mouser API returned an error"
            throw IllegalStateException(firstError)
        }

        val searchResults = root.optJSONObject("SearchResults") ?: return null
        val parts = searchResults.optJSONArray("Parts") ?: return null
        if (parts.length() == 0) return null

        val bestPart = selectBestMouserPart(parts, scannedPartNumber) ?: return null

        val mfrPartNumber = bestPart.optNonBlankString("ManufacturerPartNumber")
        val mouserPartNumber = bestPart.optNonBlankString("MouserPartNumber")
        val manufacturer = bestPart.optNonBlankString("Manufacturer")
        val category = bestPart.optNonBlankString("Category")
        val description = bestPart.optNonBlankString("Description")
        val datasheetUrl = bestPart.optNonBlankString("DataSheetUrl")
        val productUrl = bestPart.optNonBlankString("ProductDetailUrl")

        if (mfrPartNumber == null && mouserPartNumber == null && description == null) {
            return null
        }

        return ComponentDetails(
            source = ComponentSource.MOUSER,
            scannedCode = scannedPartNumber,
            manufacturerPartNumber = mfrPartNumber,
            distributorPartNumber = mouserPartNumber,
            manufacturer = manufacturer,
            category = category,
            packageType = null,
            description = description,
            datasheetUrl = datasheetUrl,
            productUrl = productUrl,
        )
    }

    private fun selectBestMouserPart(parts: JSONArray, query: String): JSONObject? {
        val normalizedQuery = query.trim()
        var firstNonNull: JSONObject? = null

        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (firstNonNull == null) {
                firstNonNull = part
            }

            val mfrPn = part.optNonBlankString("ManufacturerPartNumber")
            val mouserPn = part.optNonBlankString("MouserPartNumber")
            if (mfrPn.equals(normalizedQuery, ignoreCase = true) ||
                mouserPn.equals(normalizedQuery, ignoreCase = true)
            ) {
                return part
            }
        }

        return firstNonNull
    }

    private fun JSONObject.optNonBlankString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").trim().takeIf { it.isNotEmpty() }
    }
}

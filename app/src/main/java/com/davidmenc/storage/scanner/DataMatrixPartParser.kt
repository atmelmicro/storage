package com.davidmenc.storage.scanner

/**
 * Result of parsing an ANSI MH10.8.2 / ISO 15434 (format 06) 2D Data Matrix payload.
 */
data class DataMatrixParseResult(
    val partNumber: String,
    val fieldPrefix: String,
    val quantity: String? = null,
    val rawPayload: String,
    val fields: Map<String, String> = emptyMap(),
)

/**
 * Parses ANSI MH10.8.2 / ISO 15434 compound 2D Data Matrix barcodes (e.g., Mouser, DigiKey, Arrow)
 * to extract the component part number.
 *
 * Supports:
 * 1. Standard payloads preserving ASCII RS (0x1E), GS (0x1D), and EOT (0x04) control characters
 *    (or literal `<RS>`, `<GS>`, `<EOT>` tokens).
 * 2. Fallback heuristic parsing for `[)>06...` payloads whose GS separators were stripped.
 */
object DataMatrixPartParser {

    const val RS: Char = '\u001E'
    const val GS: Char = '\u001D'
    const val EOT: Char = '\u0004'

    private val dataIdentifierRegex = Regex("^(\\d{0,3}[A-Z])(.*)$")
    private val stripped1PRegex = Regex(
        "1P([A-Za-z0-9#\\-/.+_]+?)(?=Q\\d|1K\\d|4L[A-Z]{2}|9D\\d{4}|$)",
    )
    private val strippedPBeforeQRegex = Regex(
        "P([A-Za-z0-9#\\-/.+_]+?)(?=Q\\d)",
    )
    private val strippedQuantityRegex = Regex("Q(\\d+?)(?=1K\\d|K\\d|4L[A-Z]{2}|9D\\d{4}|1T|$)")

    private val partNumberPriority = listOf("1P", "P", "30P")

    fun parse(rawPayload: String): DataMatrixParseResult? {
        if (rawPayload.isBlank()) return null

        val normalized = rawPayload
            .replace("<RS>", RS.toString(), ignoreCase = true)
            .replace("<GS>", GS.toString(), ignoreCase = true)
            .replace("<EOT>", EOT.toString(), ignoreCase = true)

        if (normalized.contains(GS)) {
            parseSeparatedPayload(normalized, rawPayload)?.let { return it }
        }

        if (normalized.startsWith("[)>")) {
            parseStrippedPayload(normalized, rawPayload)?.let { return it }
        }

        return null
    }

    private fun parseSeparatedPayload(
        normalized: String,
        originalRaw: String,
    ): DataMatrixParseResult? {
        val cleaned = normalized.substringBefore(EOT)

        // ISO 15434 envelopes are separated by RS (0x1E); prefer format 06 envelopes if present.
        val envelopes = cleaned.split(RS).filter { it.isNotBlank() }
        val format06Envelopes = envelopes.filter { env ->
            env.startsWith("06$GS") || env.startsWith("[)>06$GS")
        }
        val targetEnvelopes = format06Envelopes.ifEmpty {
            envelopes.filter { it.contains(GS) }
        }

        if (targetEnvelopes.isEmpty()) return null

        val parsedFields = linkedMapOf<String, MutableList<String>>()

        for (envelope in targetEnvelopes) {
            val tokens = envelope.split(GS)
            for ((index, rawToken) in tokens.withIndex()) {
                val token = rawToken.trim('\r', '\n', ' ', EOT)
                if (token.isEmpty()) continue
                // Skip format header token (e.g. "06" or "[)>06")
                if (index == 0 && (token == "06" || token == "[)>06" || token == "[)>")) {
                    continue
                }

                val match = dataIdentifierRegex.matchEntire(token) ?: continue
                val di = match.groupValues[1]
                val value = match.groupValues[2].trim()
                if (value.isNotEmpty()) {
                    parsedFields.getOrPut(di) { mutableListOf() }.add(value)
                }
            }
        }

        val selectedPrefix = partNumberPriority.firstOrNull { prefix ->
            parsedFields[prefix]?.any { it.isNotBlank() } == true
        } ?: return null

        val partNumber = parsedFields[selectedPrefix]!!.first { it.isNotBlank() }
        val firstFieldMap = parsedFields.mapValues { it.value.first() }

        return DataMatrixParseResult(
            partNumber = partNumber,
            fieldPrefix = selectedPrefix,
            quantity = firstFieldMap["Q"],
            rawPayload = originalRaw,
            fields = firstFieldMap,
        )
    }

    private fun parseStrippedPayload(
        normalized: String,
        originalRaw: String,
    ): DataMatrixParseResult? {
        // Strip leading "[)>" + optional RS + optional "06"
        val body = normalized
            .removePrefix("[)>")
            .trimStart(RS)
            .removePrefix("06")
            .substringBefore(EOT)
            .trim()

        if (body.isEmpty()) return null

        val qty = strippedQuantityRegex.find(body)?.groupValues?.get(1)

        stripped1PRegex.find(body)?.let { match ->
            val value = match.groupValues[1]
            if (value.isNotBlank()) {
                return DataMatrixParseResult(
                    partNumber = value,
                    fieldPrefix = "1P",
                    quantity = qty,
                    rawPayload = originalRaw,
                )
            }
        }

        strippedPBeforeQRegex.find(body)?.let { match ->
            val value = match.groupValues[1]
            if (value.isNotBlank()) {
                return DataMatrixParseResult(
                    partNumber = value,
                    fieldPrefix = "P",
                    quantity = qty,
                    rawPayload = originalRaw,
                )
            }
        }

        return null
    }
}

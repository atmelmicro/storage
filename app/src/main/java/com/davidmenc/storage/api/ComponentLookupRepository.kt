package com.davidmenc.storage.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Fetches component details from LCSC and Mouser APIs.
 */
object ComponentLookupRepository {

    private const val LCSC_DETAIL_URL = "https://wmsc.lcsc.com/ftps/wm/product/detail?productCode="
    private const val MOUSER_SEARCH_URL = "https://api.mouser.com/api/v1/search/partnumber?apiKey="

    // TODO: Move Mouser API key to a backend service once the backend is implemented.
    private const val MOUSER_API_KEY = "b2f9da89-5c07-449f-9d1b-35b04a254541"

    private const val TIMEOUT_MS = 10_000

    private val lcscCache = ConcurrentHashMap<String, ComponentDetails>()
    private val mouserCache = ConcurrentHashMap<String, ComponentDetails>()

    suspend fun lookupLcsc(productCode: String): ComponentLookupState {
        val code = productCode.trim().uppercase()
        lcscCache[code]?.let { return ComponentLookupState.Found(it) }

        return withContext(Dispatchers.IO) {
            try {
                val encodedCode = URLEncoder.encode(code, Charsets.UTF_8.name())
                val response = httpGet("$LCSC_DETAIL_URL$encodedCode")
                val details = ComponentApiParsers.parseLcscProductJson(response, code)
                if (details != null) {
                    lcscCache[code] = details
                    ComponentLookupState.Found(details)
                } else {
                    ComponentLookupState.NotFound
                }
            } catch (e: Exception) {
                ComponentLookupState.Error(e.toUserMessage())
            }
        }
    }

    suspend fun lookupMouser(partNumber: String): ComponentLookupState {
        val normalized = partNumber.trim()
        val cacheKey = normalized.uppercase()
        mouserCache[cacheKey]?.let { return ComponentLookupState.Found(it) }

        return withContext(Dispatchers.IO) {
            try {
                val requestBody = JSONObject().apply {
                    put(
                        "SearchByPartRequest",
                        JSONObject().apply {
                            put("mouserPartNumber", normalized)
                            put("partSearchOptions", "")
                        },
                    )
                }.toString()

                val response = httpPostJson("$MOUSER_SEARCH_URL$MOUSER_API_KEY", requestBody)
                val details = ComponentApiParsers.parseMouserSearchJson(response, normalized)
                if (details != null) {
                    mouserCache[cacheKey] = details
                    ComponentLookupState.Found(details)
                } else {
                    ComponentLookupState.NotFound
                }
            } catch (e: Exception) {
                ComponentLookupState.Error(e.toUserMessage())
            }
        }
    }

    private fun httpGet(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android)")
        }

        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            body
        } finally {
            connection.disconnect()
        }
    }

    private fun httpPostJson(url: String, jsonBody: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "StorageApp/1.0")
        }

        return try {
            connection.outputStream.use { out ->
                out.write(jsonBody.toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            body
        } finally {
            connection.disconnect()
        }
    }

    private fun Exception.toUserMessage(): String {
        val msg = message?.trim()
        return if (!msg.isNullOrEmpty()) msg else "Lookup failed"
    }
}

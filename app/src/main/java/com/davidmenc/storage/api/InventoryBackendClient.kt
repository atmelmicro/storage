package com.davidmenc.storage.api

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface SaveComponentState {
    data object Idle : SaveComponentState
    data object Saving : SaveComponentState
    data class Saved(val totalQuantity: Int, val created: Boolean) : SaveComponentState
    data class Error(val message: String) : SaveComponentState
}

/**
 * Persists the configured Go backend URL and saves scanned components with quantities.
 */
object InventoryBackendClient {

    private const val PREFS_NAME = "storage_backend_prefs"
    private const val KEY_BASE_URL = "backend_base_url"
    private const val DEFAULT_BASE_URL = "http://192.168.1.100:8080"
    private const val TIMEOUT_MS = 8_000

    fun getBaseUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL)
            ?.trim()
            ?.trimEnd('/')
            .orEmpty()
            .ifEmpty { DEFAULT_BASE_URL }
    }

    fun setBaseUrl(context: Context, rawUrl: String): String {
        val normalized = normalizeUrl(rawUrl)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BASE_URL, normalized)
            .apply()
        return normalized
    }

    fun normalizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return DEFAULT_BASE_URL
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    suspend fun checkHealth(rawBaseUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeUrl(rawBaseUrl)
            val connection = (URL("$baseUrl/api/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
            }
            try {
                val code = connection.responseCode
                if (code in 200..299) {
                    Result.success(Unit)
                } else {
                    Result.failure(IOException("HTTP $code"))
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveComponent(
        baseUrl: String,
        source: ComponentSource,
        scannedCode: String,
        quantity: Int,
        location: String = "",
        details: ComponentDetails?,
    ): SaveComponentState = withContext(Dispatchers.IO) {
        try {
            val normalizedUrl = normalizeUrl(baseUrl)
            val payload = JSONObject().apply {
                put("source", source.name)
                put("scannedCode", scannedCode.trim())
                put("manufacturerPartNumber", details?.manufacturerPartNumber.orEmpty())
                put("distributorPartNumber", details?.distributorPartNumber.orEmpty())
                put("manufacturer", details?.manufacturer.orEmpty())
                put("category", details?.category.orEmpty())
                put("subcategory", details?.category.orEmpty())
                put("packageType", details?.packageType.orEmpty())
                put("description", details?.description.orEmpty())
                put("datasheetUrl", details?.datasheetUrl.orEmpty())
                put("productUrl", details?.productUrl.orEmpty())
                put("quantity", quantity)
                put("location", location.trim())
                put("mode", "add")
            }.toString()

            val connection = (URL("$normalizedUrl/api/components").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
            }

            try {
                connection.outputStream.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

                if (code !in 200..299) {
                    val errorMsg = try {
                        JSONObject(body).optString("error").takeIf { it.isNotBlank() }
                    } catch (_: Exception) {
                        null
                    } ?: "HTTP $code"
                    return@withContext SaveComponentState.Error(errorMsg)
                }

                val root = JSONObject(body)
                val comp = root.optJSONObject("component")
                val totalQty = comp?.optInt("quantity", quantity) ?: quantity
                val created = root.optBoolean("created", false)
                SaveComponentState.Saved(totalQuantity = totalQty, created = created)
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            SaveComponentState.Error(e.message?.takeIf { it.isNotBlank() } ?: "Cannot reach server")
        }
    }
}

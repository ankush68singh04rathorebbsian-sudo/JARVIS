package com.jarvis.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

internal enum class ConnectorKind(val label: String) {
    CUSTOM_WEBHOOK("HTTPS Webhook / MCP"),
    GOOGLE_SHEETS("Google Sheets / Apps Script"),
    EXCEL_GRAPH("Microsoft Excel / Graph"),
    OPENAI_COMPAT("ChatGPT / OpenAI Tool")
}

internal data class JarvisConnector(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kind: ConnectorKind = ConnectorKind.CUSTOM_WEBHOOK,
    val endpointUrl: String,
    val method: String = "POST",
    val authHeaderName: String = "Authorization",
    val authSecret: String = "",
    val description: String = "",
    val enabled: Boolean = true
)

internal data class LinkedSpreadsheet(
    val id: String = UUID.randomUUID().toString(),
    val alias: String,
    val uriString: String
)

internal data class ConnectorState(
    val connectors: List<JarvisConnector> = emptyList(),
    val spreadsheets: List<LinkedSpreadsheet> = emptyList()
)

/**
 * Fully private, device-encrypted Connectors & Linked Files Hub.
 * Zero URLs, API tokens, or personal spreadsheet URIs ever live in this public repository —
 * users connect their own apps/tools locally inside the APK, encrypted with Android Keystore AES-256-GCM.
 */
internal object JarvisConnectorStore {
    private const val PREFS = "jarvis_connectors_vault"
    private const val DATA = "encrypted_connectors"
    private const val IV = "connectors_iv"

    fun isSafeHttpsUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true) && trimmed.length > 10 &&
            !trimmed.contains(" ") && !trimmed.contains("\n")
    }

    fun load(context: Context): ConnectorState {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ct = prefs.getString(DATA, null) ?: return ConnectorState()
        val iv = prefs.getString(IV, null) ?: return ConnectorState()
        val raw = ProviderConfigStore.decryptLocal(ct, iv) ?: return ConnectorState()
        return runCatching { decodeJson(raw) }.getOrDefault(ConnectorState())
    }

    fun save(context: Context, state: ConnectorState) {
        val (ct, iv) = ProviderConfigStore.encryptLocal(encodeJson(state))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(DATA, ct)
            .putString(IV, iv)
            .apply()
    }

    internal fun encodeJson(state: ConnectorState): String {
        val connArr = JSONArray()
        state.connectors.forEach { c ->
            connArr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name.trim())
                    .put("kind", c.kind.name)
                    .put("endpointUrl", c.endpointUrl.trim())
                    .put("method", if (c.method.equals("GET", true)) "GET" else "POST")
                    .put("authHeaderName", c.authHeaderName.trim())
                    .put("authSecret", c.authSecret)
                    .put("description", c.description.trim())
                    .put("enabled", c.enabled)
            )
        }
        val sheetArr = JSONArray()
        state.spreadsheets.forEach { s ->
            sheetArr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("alias", s.alias.trim())
                    .put("uriString", s.uriString)
            )
        }
        return JSONObject()
            .put("connectors", connArr)
            .put("spreadsheets", sheetArr)
            .toString()
    }

    internal fun decodeJson(raw: String): ConnectorState {
        val root = JSONObject(raw)
        val connArr = root.optJSONArray("connectors") ?: JSONArray()
        val connectors = (0 until connArr.length()).mapNotNull { i ->
            val obj = connArr.optJSONObject(i) ?: return@mapNotNull null
            val url = obj.optString("endpointUrl").trim()
            val name = obj.optString("name").trim()
            if (name.isBlank() || !isSafeHttpsUrl(url)) return@mapNotNull null
            val kind = runCatching { ConnectorKind.valueOf(obj.optString("kind")) }
                .getOrDefault(ConnectorKind.CUSTOM_WEBHOOK)
            JarvisConnector(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                name = name,
                kind = kind,
                endpointUrl = url,
                method = if (obj.optString("method").equals("GET", true)) "GET" else "POST",
                authHeaderName = obj.optString("authHeaderName").ifBlank { "Authorization" },
                authSecret = obj.optString("authSecret"),
                description = obj.optString("description"),
                enabled = obj.optBoolean("enabled", true)
            )
        }
        val sheetArr = root.optJSONArray("spreadsheets") ?: JSONArray()
        val sheets = (0 until sheetArr.length()).mapNotNull { i ->
            val obj = sheetArr.optJSONObject(i) ?: return@mapNotNull null
            val alias = obj.optString("alias").trim()
            val uri = obj.optString("uriString").trim()
            if (alias.isBlank() || uri.isBlank()) return@mapNotNull null
            LinkedSpreadsheet(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                alias = alias,
                uriString = uri
            )
        }
        return ConnectorState(connectors = connectors, spreadsheets = sheets)
    }

    /** Calls an enabled HTTPS connector with secret redaction on responses/errors. */
    fun invoke(connector: JarvisConnector, payloadText: String = ""): Result<String> = runCatching {
        require(connector.enabled) { "${connector.name} is disabled." }
        require(isSafeHttpsUrl(connector.endpointUrl)) { "Connector URL must use https://." }
        val conn = (URL(connector.endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = connector.method
            connectTimeout = 10_000
            readTimeout = 25_000
            setRequestProperty("Accept", "application/json, text/plain, */*")
            if (connector.authSecret.isNotBlank() && connector.authHeaderName.isNotBlank()) {
                val value = if (connector.authHeaderName.equals("Authorization", true) &&
                    !connector.authSecret.startsWith("Bearer ", true) &&
                    !connector.authSecret.startsWith("Basic ", true)
                ) "Bearer ${connector.authSecret}" else connector.authSecret
                setRequestProperty(connector.authHeaderName, value)
            }
            if (connector.method == "POST") {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (connector.method == "POST") {
                val body = JSONObject()
                    .put("source", "jarvis-android")
                    .put("connector", connector.name)
                    .put("query", payloadText)
                    .toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty().take(1200)
            val safe = if (connector.authSecret.isNotBlank()) raw.replace(connector.authSecret, "[redacted]") else raw
            if (status !in 200..299) {
                throw IllegalStateException("HTTP $status: ${safe.ifBlank { "request rejected" }}")
            }
            safe.ifBlank { "HTTP $status OK (empty body)" }
        } finally {
            conn.disconnect()
        }
    }
}

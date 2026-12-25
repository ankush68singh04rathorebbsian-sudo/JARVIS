package com.jarvis.android

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

internal data class GeminiAnswer(
    val text: String,
    val model: String,
    val keyLabel: String,
    val attempts: Int
)

internal data class GeminiMessage(
    val role: String, // "user" or "model"
    val text: String
)

internal class GeminiHttpException(
    val status: Int,
    val providerMessage: String
) : Exception("Gemini HTTP $status: $providerMessage")

internal object GeminiFailureClassifier {
    fun isKeyFailure(status: Int): Boolean = status == 401 || status == 403
    fun isQuotaOrRateLimit(status: Int): Boolean = status == 429
    fun isModelUnavailable(status: Int, message: String): Boolean {
        val normalized = message.lowercase()
        return status == 503 ||
            (status == 404 && (normalized.contains("model") || normalized.contains("not found"))) ||
            (status == 400 && listOf("model", "not supported", "not available", "unsupported").any(normalized::contains))
    }
}

internal fun interface GeminiTransport {
    fun generate(model: String, apiKey: String, prompt: String): String

    /** Default adapter keeps deterministic test transports compatible. */
    fun stream(model: String, apiKey: String, prompt: String, onText: (String) -> Unit): String {
        val result = generate(model, apiKey, prompt)
        onText(result)
        return result
    }

    /** Optional multimodal JPEG vision streaming adapter. */
    fun streamWithImages(
        model: String,
        apiKey: String,
        prompt: String,
        images: List<ByteArray>,
        onText: (String) -> Unit
    ): String = stream(model, apiKey, prompt, onText)

    /** Multi-turn structured request adapter. */
    fun streamConversation(
        model: String,
        apiKey: String,
        systemInstruction: String?,
        messages: List<GeminiMessage>,
        onText: (String) -> Unit
    ): String {
        val flattened = buildString {
            if (!systemInstruction.isNullOrBlank()) append(systemInstruction).append("\n\n")
            messages.forEach { msg ->
                append(if (msg.role == "model") "JARVIS: " else "User: ")
                append(msg.text).append("\n")
            }
        }.trim()
        return stream(model, apiKey, flattened, onText)
    }
}

internal class GeminiFailoverGateway(
    private val transport: GeminiTransport = GeminiRestTransport,
    private val clock: () -> Long = System::currentTimeMillis
) {
    // Thread-safe cooldown maps; 429 cooldown is scoped to key+model so other models can still be tried.
    private val quotaCooldownUntil = ConcurrentHashMap<String, Long>()
    private val invalidKeyCooldownUntil = ConcurrentHashMap<String, Long>()

    fun clearCooldowns() {
        quotaCooldownUntil.clear()
        invalidKeyCooldownUntil.clear()
    }

    fun activeCooldownCount(): Int {
        val now = clock()
        return quotaCooldownUntil.values.count { it > now } +
            invalidKeyCooldownUntil.values.count { it > now }
    }

    fun ask(
        settings: GeminiProviderSettings,
        prompt: String,
        onRoute: (String) -> Unit = {}
    ): GeminiAnswer = askStreaming(settings, prompt, onRoute) {}

    fun askStreaming(
        settings: GeminiProviderSettings,
        prompt: String,
        onRoute: (String) -> Unit = {},
        onText: (String) -> Unit
    ): GeminiAnswer {
        require(prompt.isNotBlank()) { "Prompt is empty." }
        return routeWithFailover(settings, onRoute) { model, secret ->
            transport.stream(model, secret, prompt, onText)
        }
    }

    fun askStreamingWithImages(
        settings: GeminiProviderSettings,
        prompt: String,
        images: List<ByteArray>,
        onRoute: (String) -> Unit = {},
        onText: (String) -> Unit
    ): GeminiAnswer {
        require(prompt.isNotBlank()) { "Prompt is empty." }
        return routeWithFailover(settings, onRoute) { model, secret ->
            transport.streamWithImages(model, secret, prompt, images, onText)
        }
    }

    fun askStreamingConversation(
        settings: GeminiProviderSettings,
        systemInstruction: String,
        messages: List<GeminiMessage>,
        onRoute: (String) -> Unit = {},
        onText: (String) -> Unit
    ): GeminiAnswer {
        require(messages.any { it.text.isNotBlank() }) { "Prompt is empty." }
        return routeWithFailover(settings, onRoute) { model, secret ->
            transport.streamConversation(model, secret, systemInstruction, messages, onText)
        }
    }

    private fun routeWithFailover(
        settings: GeminiProviderSettings,
        onRoute: (String) -> Unit,
        invoke: (model: String, apiKey: String) -> String
    ): GeminiAnswer {
        val keys = settings.keys.filter { it.enabled && it.secret.isNotBlank() }
        require(keys.isNotEmpty()) { "Add at least one enabled Gemini API key in Provider Settings." }
        val models = settings.models.filter(String::isNotBlank).distinct()
        require(models.isNotEmpty()) { "Add at least one Gemini model in Provider Settings." }

        val modelOrder = if (settings.selectedModel in models) {
            listOf(settings.selectedModel) + models.filterNot { it == settings.selectedModel }
        } else models
        val effectiveModels = if (settings.modelFailoverEnabled) modelOrder else listOf(modelOrder.first())
        val effectiveKeys = if (settings.keyFailoverEnabled) keys else listOf(keys.first())
        var attempts = 0
        val failures = mutableListOf<String>()

        for (model in effectiveModels) {
            for (key in effectiveKeys) {
                val now = clock()
                val cooldownId = "${key.id}:$model"
                if ((quotaCooldownUntil[cooldownId] ?: 0L) > now) continue
                if ((invalidKeyCooldownUntil[key.id] ?: 0L) > now) continue
                attempts++
                onRoute("Trying $model with ${key.label}")
                try {
                    val text = invoke(model, key.secret)
                    return GeminiAnswer(text, model, key.label, attempts)
                } catch (error: GeminiHttpException) {
                    val safeMessage = error.providerMessage.replace(key.secret, "[redacted]")
                    failures += "$model / ${key.label}: HTTP ${error.status} — $safeMessage"
                    when {
                        GeminiFailureClassifier.isKeyFailure(error.status) -> {
                            invalidKeyCooldownUntil[key.id] = clock() + 3_600_000L
                            continue
                        }
                        GeminiFailureClassifier.isQuotaOrRateLimit(error.status) -> {
                            quotaCooldownUntil[cooldownId] = clock() + settings.cooldownSeconds * 1_000L
                            continue
                        }
                        GeminiFailureClassifier.isModelUnavailable(error.status, error.providerMessage) -> break
                        error.status in 500..599 -> break
                        else -> throw error
                    }
                } catch (error: IOException) {
                    // Network failures don't implicate keys or models.
                    throw error
                }
            }
        }
        if (attempts == 0) {
            throw IllegalStateException("All configured keys are currently cooling down. Wait for the cooldown or clear cooldowns in Provider Settings.")
        }
        throw IllegalStateException(
            "All configured key/model routes failed after $attempts attempt(s). " +
                failures.takeLast(4).joinToString(" | ") +
                " Check key validity, model access, project quota, network, and cooldown settings."
        )
    }

    companion object {
        /** Queries Google's model catalog using the first enabled key so users can verify live model IDs. */
        fun fetchAvailableModels(apiKey: String): List<String> {
            require(apiKey.isNotBlank()) { "Add an API key first to fetch models." }
            val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models")
            val connection = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("x-goog-api-key", apiKey)
            }
            return try {
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (status !in 200..299) {
                    val msg = runCatching {
                        JSONObject(body).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty().ifBlank { "HTTP $status" }
                    throw GeminiHttpException(status, msg.replace(apiKey, "[redacted]"))
                }
                val models = JSONObject(body).optJSONArray("models") ?: JSONArray()
                (0 until models.length()).mapNotNull { idx ->
                    val item = models.optJSONObject(idx) ?: return@mapNotNull null
                    val methods = item.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                    val supportsGenerate = (0 until methods.length()).any {
                        methods.optString(it) == "generateContent"
                    }
                    if (!supportsGenerate) return@mapNotNull null
                    item.optString("name").removePrefix("models/").trim()
                        .takeIf { it.startsWith("gemini-") }
                }.distinct().sortedDescending()
            } finally {
                connection.disconnect()
            }
        }
    }
}

private object GeminiRestTransport : GeminiTransport {
    override fun generate(model: String, apiKey: String, prompt: String): String =
        buildString { stream(model, apiKey, prompt) { append(it) } }

    override fun stream(
        model: String,
        apiKey: String,
        prompt: String,
        onText: (String) -> Unit
    ): String = streamConversation(
        model = model,
        apiKey = apiKey,
        systemInstruction = null,
        messages = listOf(GeminiMessage("user", prompt)),
        onText = onText
    )

    override fun streamWithImages(
        model: String,
        apiKey: String,
        prompt: String,
        images: List<ByteArray>,
        onText: (String) -> Unit
    ): String = streamInternal(
        model = model,
        apiKey = apiKey,
        systemInstruction = null,
        messages = listOf(GeminiMessage("user", prompt)),
        images = images,
        onText = onText
    )

    override fun streamConversation(
        model: String,
        apiKey: String,
        systemInstruction: String?,
        messages: List<GeminiMessage>,
        onText: (String) -> Unit
    ): String = streamInternal(
        model = model,
        apiKey = apiKey,
        systemInstruction = systemInstruction,
        messages = messages,
        images = emptyList(),
        onText = onText
    )

    private fun streamInternal(
        model: String,
        apiKey: String,
        systemInstruction: String?,
        messages: List<GeminiMessage>,
        images: List<ByteArray>,
        onText: (String) -> Unit
    ): String {
        val endpoint = URL(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse"
        )
        val contents = JSONArray()
        messages.forEachIndexed { idx, msg ->
            if (msg.text.isNotBlank()) {
                val parts = JSONArray().put(JSONObject().put("text", msg.text))
                if (idx == messages.lastIndex && images.isNotEmpty()) {
                    images.take(2).forEach { jpeg ->
                        if (jpeg.isNotEmpty()) {
                            parts.put(
                                JSONObject().put(
                                    "inline_data",
                                    JSONObject()
                                        .put("mime_type", "image/jpeg")
                                        .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
                                )
                            )
                        }
                    }
                }
                contents.put(
                    JSONObject()
                        .put("role", if (msg.role == "model") "model" else "user")
                        .put("parts", parts)
                )
            }
        }
        val payload = JSONObject().put("contents", contents)
        if (!systemInstruction.isNullOrBlank()) {
            payload.put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
        }
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("x-goog-api-key", apiKey)
        }

        try {
            connection.outputStream.use {
                it.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val body = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val message = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty().ifBlank { "Provider rejected the request." }
                throw GeminiHttpException(status, message)
            }

            val accumulated = StringBuilder()
            connection.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    if (!line.startsWith("data:")) return@forEach
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") return@forEach
                    val delta = runCatching {
                        val parts = JSONObject(data)
                            .optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                        if (parts == null) "" else
                            (0 until parts.length()).mapNotNull { index ->
                                parts.optJSONObject(index)?.optString("text")?.takeIf(String::isNotBlank)
                            }.joinToString("")
                    }.getOrDefault("")
                    if (delta.isNotEmpty()) {
                        accumulated.append(delta)
                        onText(delta)
                    }
                }
            }
            return accumulated.toString().ifBlank {
                "Gemini returned no text. The response may have been blocked or empty."
            }
        } finally {
            connection.disconnect()
        }
    }
}

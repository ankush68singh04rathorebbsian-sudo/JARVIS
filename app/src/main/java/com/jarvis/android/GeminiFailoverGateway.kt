package com.jarvis.android

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal data class GeminiAnswer(
    val text: String,
    val model: String,
    val keyLabel: String,
    val attempts: Int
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
}

internal class GeminiFailoverGateway(
    private val transport: GeminiTransport = GeminiRestTransport
) {
    // 429 cooldown is scoped to a key+model pair: a different model may have a separate quota.
    private val quotaCooldownUntil = mutableMapOf<String, Long>()
    private val invalidKeyCooldownUntil = mutableMapOf<String, Long>()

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
                val currentTime = System.currentTimeMillis()
                val cooldownId = "${key.id}:$model"
                if ((quotaCooldownUntil[cooldownId] ?: 0L) > currentTime) continue
                if ((invalidKeyCooldownUntil[key.id] ?: 0L) > currentTime) continue
                attempts++
                onRoute("Trying $model with ${key.label}")
                try {
                    val text = transport.stream(model, key.secret, prompt, onText)
                    return GeminiAnswer(text, model, key.label, attempts)
                } catch (error: GeminiHttpException) {
                    val safeMessage = error.providerMessage.replace(key.secret, "[redacted]")
                    failures += "$model / ${key.label}: HTTP ${error.status} — $safeMessage"
                    when {
                        GeminiFailureClassifier.isKeyFailure(error.status) -> {
                            invalidKeyCooldownUntil[key.id] = System.currentTimeMillis() + 3_600_000L
                            continue
                        }
                        GeminiFailureClassifier.isQuotaOrRateLimit(error.status) -> {
                            quotaCooldownUntil[cooldownId] = System.currentTimeMillis() + settings.cooldownSeconds * 1_000L
                            continue
                        }
                        GeminiFailureClassifier.isModelUnavailable(error.status, error.providerMessage) -> break
                        error.status in 500..599 -> break
                        else -> throw error
                    }
                } catch (error: IOException) {
                    // A network failure is not evidence that a key or model is bad.
                    throw error
                }
            }
            if (!settings.modelFailoverEnabled) break
        }
        if (attempts == 0) {
            throw IllegalStateException("All configured keys are currently cooling down. Wait for the configured cooldown or review key status.")
        }
        throw IllegalStateException(
            "All configured key/model routes failed after $attempts attempt(s). " +
                failures.takeLast(4).joinToString(" | ") +
                " Check key validity, model access, project quota, network and cooldown settings."
        )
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
    ): String {
        val endpoint = URL(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse"
        )
        val payload = JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", prompt))
                    )
                )
            )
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

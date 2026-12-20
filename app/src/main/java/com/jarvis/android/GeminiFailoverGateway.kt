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
                    val text = transport.generate(model, key.secret, prompt)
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
    override fun generate(model: String, apiKey: String, prompt: String): String {
        val endpoint = URL(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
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
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }

        try {
            connection.outputStream.use {
                it.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val message = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty().ifBlank { "Provider rejected the request." }
                throw GeminiHttpException(status, message)
            }
            return JSONObject(body)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.let { parts ->
                    (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text") }
                        .filter(String::isNotBlank)
                        .joinToString("\n")
                }
                ?.takeIf(String::isNotBlank)
                ?: "Gemini returned no text. The response may have been blocked or empty."
        } finally {
            connection.disconnect()
        }
    }
}

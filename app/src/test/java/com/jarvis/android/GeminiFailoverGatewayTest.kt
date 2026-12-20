package com.jarvis.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiFailoverGatewayTest {
    @Test fun rotatesToNextKeyWhenFirstKeyIsRateLimited() {
        val calls = mutableListOf<String>()
        val transport = GeminiTransport { model, key, _ ->
            calls += "$model:$key"
            if (key == "key-a") throw GeminiHttpException(429, "quota exceeded")
            "success"
        }
        val gateway = GeminiFailoverGateway(transport)
        val settings = GeminiProviderSettings(
            keys = listOf(
                GeminiKeySlot(id = "a", label = "A", secret = "key-a"),
                GeminiKeySlot(id = "b", label = "B", secret = "key-b")
            ),
            models = listOf("gemini-test-fast"),
            selectedModel = "gemini-test-fast"
        )

        val answer = gateway.ask(settings, "hello")

        assertEquals("success", answer.text)
        assertEquals("B", answer.keyLabel)
        assertEquals(2, answer.attempts)
        assertEquals(listOf("gemini-test-fast:key-a", "gemini-test-fast:key-b"), calls)
    }

    @Test fun switchesModelWhenPreferredModelIsUnavailable() {
        val calls = mutableListOf<String>()
        val transport = GeminiTransport { model, key, _ ->
            calls += "$model:$key"
            if (model == "model-primary") throw GeminiHttpException(404, "model not found")
            "fallback model response"
        }
        val gateway = GeminiFailoverGateway(transport)
        val settings = GeminiProviderSettings(
            keys = listOf(GeminiKeySlot(id = "a", label = "A", secret = "key-a")),
            models = listOf("model-primary", "model-fallback"),
            selectedModel = "model-primary"
        )

        val answer = gateway.ask(settings, "hello")

        assertEquals("model-fallback", answer.model)
        assertEquals("fallback model response", answer.text)
        assertEquals(2, answer.attempts)
        assertTrue(calls.contains("model-fallback:key-a"))
    }

    @Test fun respectsDisabledKeyFailover() {
        var attempts = 0
        val transport = GeminiTransport { _, _, _ ->
            attempts++
            throw GeminiHttpException(429, "quota exceeded")
        }
        val gateway = GeminiFailoverGateway(transport)
        val settings = GeminiProviderSettings(
            keys = listOf(
                GeminiKeySlot(id = "a", label = "A", secret = "key-a"),
                GeminiKeySlot(id = "b", label = "B", secret = "key-b")
            ),
            models = listOf("model-one"),
            selectedModel = "model-one",
            keyFailoverEnabled = false
        )

        runCatching { gateway.ask(settings, "hello") }

        assertEquals(1, attempts)
    }

    @Test fun forwardsIncrementalResponseDeltas() {
        val transport = object : GeminiTransport {
            override fun generate(model: String, apiKey: String, prompt: String): String = "unused"
            override fun stream(
                model: String,
                apiKey: String,
                prompt: String,
                onText: (String) -> Unit
            ): String {
                onText("JARVIS is")
                onText(" responding live.")
                return "JARVIS is responding live."
            }
        }
        val gateway = GeminiFailoverGateway(transport)
        val settings = GeminiProviderSettings(
            keys = listOf(GeminiKeySlot(id = "a", label = "A", secret = "key-a")),
            models = listOf("gemini-test-fast"),
            selectedModel = "gemini-test-fast"
        )
        val deltas = mutableListOf<String>()

        val answer = gateway.askStreaming(settings, "hello", onText = deltas::add)

        assertEquals(listOf("JARVIS is", " responding live."), deltas)
        assertEquals("JARVIS is responding live.", answer.text)
    }
}

package com.jarvis.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiFailureClassifierTest {
    @Test fun quotaAndRateLimitAreKeyRetryConditions() {
        assertTrue(GeminiFailureClassifier.isQuotaOrRateLimit(429))
        assertFalse(GeminiFailureClassifier.isQuotaOrRateLimit(500))
    }

    @Test fun authenticationFailuresAreKeyRetryConditions() {
        assertTrue(GeminiFailureClassifier.isKeyFailure(401))
        assertTrue(GeminiFailureClassifier.isKeyFailure(403))
        assertFalse(GeminiFailureClassifier.isKeyFailure(404))
    }

    @Test fun modelFallbackRequiresModelSpecificFailure() {
        assertTrue(GeminiFailureClassifier.isModelUnavailable(404, "model not found"))
        assertTrue(GeminiFailureClassifier.isModelUnavailable(400, "model is not supported"))
        assertTrue(GeminiFailureClassifier.isModelUnavailable(503, "service unavailable"))
        assertFalse(GeminiFailureClassifier.isModelUnavailable(400, "invalid prompt contents"))
    }
}

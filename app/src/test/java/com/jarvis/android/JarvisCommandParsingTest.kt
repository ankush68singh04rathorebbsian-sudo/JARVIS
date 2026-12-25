package com.jarvis.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisCommandParsingTest {
    @Test fun extractsCapitalizedAppCommandsWithoutKeepingPrefix() {
        assertEquals("YouTube", JarvisAppCommandRouter.extractAppTarget("Open YouTube"))
        assertEquals("YouTube", JarvisAppCommandRouter.extractAppTarget("Please open the YouTube app."))
        assertEquals("YouTube", JarvisAppCommandRouter.extractAppTarget("Hey Jarvis, go to YouTube"))
        assertEquals("Spotify", JarvisAppCommandRouter.extractAppTarget("Launch Spotify."))
        assertEquals("WhatsApp", JarvisAppCommandRouter.extractAppTarget("START WhatsApp app!"))
        assertEquals("", JarvisAppCommandRouter.extractAppTarget("What is the weather?"))
    }

    @Test fun stripsTrailingPunctuationFromVoiceTranscripts() {
        assertEquals("Open Settings", JarvisAppCommandRouter.stripTrailingPunctuation("  Open Settings.?! "))
        assertEquals("Read screen", JarvisAppCommandRouter.stripTrailingPunctuation("Read screen,"))
    }

    @Test fun matchesBestInstalledAppLabelAcrossExactPrefixContainsAndPunctuation() {
        val labels = listOf("YouTube Music", "YouTube", "Google Chrome", "Wi-Fi Analyzer")
        assertEquals(1, JarvisAppCommandRouter.selectBestAppLabelMatch(labels, "youtube"))
        assertEquals(0, JarvisAppCommandRouter.selectBestAppLabelMatch(labels, "youtube mus"))
        assertEquals(2, JarvisAppCommandRouter.selectBestAppLabelMatch(labels, "chrome"))
        assertEquals(3, JarvisAppCommandRouter.selectBestAppLabelMatch(labels, "wifi analyzer"))
        assertEquals(null, JarvisAppCommandRouter.selectBestAppLabelMatch(labels, "nonexistentapp"))
    }

    @Test fun detectsMultiStepOpenAndAutomationIntents() {
        assertTrue(JarvisAppCommandRouter.isMultiStepOpen("Open Settings and find Battery"))
        assertTrue(JarvisAppCommandRouter.isMultiStepOpen("Launch YouTube then search music"))
        assertFalse(JarvisAppCommandRouter.isMultiStepOpen("Open YouTube"))

        assertTrue(JarvisAppCommandRouter.isAutomationIntent("Read screen."))
        assertTrue(JarvisAppCommandRouter.isAutomationIntent("Scroll down"))
        assertTrue(JarvisAppCommandRouter.isAutomationIntent("Guide me to dark mode"))
        assertFalse(JarvisAppCommandRouter.isAutomationIntent("Tell me a joke"))
    }

    @Test fun stripsMarkdownForCleanTtsSpeech() {
        assertEquals("Open Settings now", cleanForSpeech("**Open** `Settings` #now"))
        assertEquals("First step Second step", cleanForSpeech("- First step\n- Second step"))
        assertEquals(
            "Here is the answer. Done.",
            cleanForSpeech("Here is the answer. ```kotlin\nval x = 1\n``` {\"verb\":\"tap\"} Done.")
        )
        assertEquals(
            "Visit link for info",
            cleanForSpeech("Visit https://example.com/a for <b>info</b>")
        )
        assertEquals(
            "Plain answer only.",
            cleanForReadableDisplay("Plain **answer** only. ```python\nprint(1)\n``` {\"k\":\"v\"} <div></div>")
        )
    }

    @Test fun drainsRealtimeSpeechChunksAtLowLatency() {
        val buf = StringBuilder("Hello there my friend ")
        val first = drainRealtimeSpeechChunks(buf, isFirstChunk = true)
        assertEquals(listOf("Hello there my"), first)
        assertEquals("friend ", buf.toString())

        buf.append("here is the answer, ")
        val next = drainRealtimeSpeechChunks(buf, isFirstChunk = false)
        assertEquals(listOf("friend here is the answer,"), next)
        assertEquals(" ", buf.toString())
    }
}

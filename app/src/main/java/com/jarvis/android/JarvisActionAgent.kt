package com.jarvis.android

import android.content.Context
import com.jarvis.android.actioncore.Agent
import com.jarvis.android.actioncore.AgentConfig
import com.jarvis.android.actioncore.AgentEvent
import com.jarvis.android.actioncore.Mode
import com.jarvis.android.actioncore.NORM1000
import com.jarvis.android.actioncore.Provider
import com.jarvis.android.actioncore.ProviderException
import java.util.concurrent.atomic.AtomicBoolean

/** Uses JARVIS's shared encrypted multi-key Gemini gateway as Action's model provider (with optional vision JPEG). */
internal class JarvisActionProvider(
    private val settings: GeminiProviderSettings,
    private val gateway: GeminiFailoverGateway,
    private val device: JarvisActionDevice
) : Provider {
    override val name: String = "JARVIS Gemini multi-key gateway"
    override val space: String = NORM1000

    override fun stream(
        system: String,
        user: String,
        images: List<ByteArray>,
        maxTokens: Int,
        cancel: AtomicBoolean,
        onText: (String) -> Unit
    ) {
        if (cancel.get()) return
        val hasVision = images.any { it.isNotEmpty() }
        val prompt = buildString {
            append(system)
            append("\n\n")
            append(user)
            append("\n\n")
            append(
                if (hasVision) {
                    "JARVIS adapter note: a downscaled screenshot image is attached alongside the accessibility element table. " +
                        "Use both visual details (such as video lengths, thumbnails, icons) and element IDs (#N). Prefer #N over guessed coordinates."
                } else {
                    "JARVIS adapter note: no screenshot image is supplied (Vision Mode is off). " +
                        "Use only the visible accessibility element table and app label above. " +
                        "Prefer element IDs (#N) over guessed coordinates. Never invent screen contents."
                }
            )
        }
        try {
            if (hasVision) {
                gateway.askStreamingWithImages(
                    settings = settings,
                    prompt = prompt,
                    images = images.filter { it.isNotEmpty() },
                    onRoute = { route ->
                        if (!cancel.get()) device.event(AgentEvent.Status(route))
                    },
                    onText = { delta -> if (!cancel.get()) onText(delta) }
                )
            } else {
                gateway.askStreaming(
                    settings = settings,
                    prompt = prompt,
                    onRoute = { route ->
                        if (!cancel.get()) device.event(AgentEvent.Status(route))
                    },
                    onText = { delta -> if (!cancel.get()) onText(delta) }
                )
            }
        } catch (error: Exception) {
            throw ProviderException(error.message ?: "Gemini request failed.")
        }
    }
}

internal object JarvisActionAgent {
    @Volatile private var activeAgent: Agent? = null
    private val startGuard = AtomicBoolean(false)

    fun isRunning(): Boolean = startGuard.get()

    fun stop() {
        JarvisRuntime.cancelPendingConfirmation()
        JarvisRuntime.clearHighlight()
        activeAgent?.stop("Stopped by user.")
    }

    fun start(context: Context, task: String, mode: Mode = Mode.DRY_RUN): Boolean {
        if (task.isBlank()) return false
        val service = JarvisAccessibilityService.currentService() ?: return false
        val settings = ProviderConfigStore.load(context)
        if (settings.keys.none { it.enabled && it.secret.isNotBlank() }) return false

        if (!startGuard.compareAndSet(false, true)) return false
        JarvisRuntime.onAgentStarted(task, mode)
        Thread({
            val device = JarvisActionDevice(service, visionEnabled = settings.visionEnabled)
            val provider = JarvisActionProvider(settings, JarvisRuntime.gateway, device)
            val config = AgentConfig(
                mode = mode,
                maxTurns = settings.maxAgentTurns.coerceIn(5, GeminiProviderSettings.MAX_ALLOWED_TURNS),
                maxSeconds = settings.agentTimeoutSeconds.coerceIn(60, GeminiProviderSettings.MAX_ALLOWED_TIMEOUT_SECONDS),
                maxTokens = 1000,
                confirmations = true
            )
            val agent = Agent(provider, device, config)
            activeAgent = agent
            try {
                agent.run(task)
            } catch (err: Exception) {
                JarvisRuntime.onAgentFinished(err.message ?: "Agent run failed.", isError = true)
            } finally {
                activeAgent = null
                startGuard.set(false)
                JarvisRuntime.clearHighlight()
            }
        }, "jarvis-action-agent").apply {
            isDaemon = true
            start()
        }
        return true
    }
}

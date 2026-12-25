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

/** Uses JARVIS's shared encrypted multi-key Gemini gateway as Action's model provider. */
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
        val prompt = buildString {
            append(system)
            append("\n\n")
            append(user)
            append("\n\n")
            append(
                "JARVIS adapter note: no screenshot image is supplied in this build. " +
                    "Use only the visible accessibility element table and app label above. " +
                    "Prefer element IDs (#N) over guessed coordinates. Never invent screen contents."
            )
        }
        try {
            gateway.askStreaming(
                settings = settings,
                prompt = prompt,
                onRoute = { route ->
                    if (!cancel.get()) device.event(AgentEvent.Status(route))
                },
                onText = { delta -> if (!cancel.get()) onText(delta) }
            )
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
            val device = JarvisActionDevice(service)
            val provider = JarvisActionProvider(settings, JarvisRuntime.gateway, device)
            val config = AgentConfig(
                mode = mode,
                maxTurns = 6,
                maxSeconds = 90,
                maxTokens = 900,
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

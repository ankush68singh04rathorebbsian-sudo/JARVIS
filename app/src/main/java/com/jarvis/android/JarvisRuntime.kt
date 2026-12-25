package com.jarvis.android

import com.jarvis.android.actioncore.Mode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal enum class AgentStepKind {
    STATUS,
    PLAN,
    EXEC,
    HIGHLIGHT,
    BLOCKED,
    CONFIRM,
    SPEAK,
    DONE,
    ERROR
}

internal data class AgentStep(
    val id: Long,
    val timestampMs: Long,
    val kind: AgentStepKind,
    val text: String
)

internal data class AgentUiState(
    val running: Boolean = false,
    val mode: Mode = Mode.DRY_RUN,
    val activeTask: String = "",
    val latestMessage: String = "Agent idle. Choose Dry Run, Guide, or Safe Act to inspect or automate the screen.",
    val steps: List<AgentStep> = emptyList()
)

internal data class OverlayHighlight(
    val id: Long,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val label: String,
    val isRisky: Boolean = false,
    val durationMs: Long = 1800L
)

internal data class PendingConfirmation(
    val id: Long,
    val question: String,
    val reason: String,
    val expiresAtMs: Long,
    private val latch: CountDownLatch = CountDownLatch(1),
    private val approved: AtomicBoolean = AtomicBoolean(false)
) {
    fun resolve(allow: Boolean) {
        approved.set(allow)
        latch.countDown()
    }

    fun awaitDecision(timeoutSeconds: Long = 30L): Boolean {
        val answered = latch.await(timeoutSeconds, TimeUnit.SECONDS)
        return answered && approved.get()
    }
}

/**
 * Process-scoped runtime hub shared by MainActivity, JarvisWakeWordService,
 * JarvisOverlayService, JarvisAccessibilityService, and JarvisActionAgent.
 * Keeping the gateway here ensures 429/401 cooldowns survive Activity rotation.
 */
internal object JarvisRuntime {
    val gateway: GeminiFailoverGateway = GeminiFailoverGateway()

    private val stepSeq = AtomicLong(1L)
    private val confirmSeq = AtomicLong(1L)
    private val highlightSeq = AtomicLong(1L)

    private val _agentState = MutableStateFlow(AgentUiState())
    val agentState: StateFlow<AgentUiState> = _agentState.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingConfirmation?>(null)
    val pendingConfirmation: StateFlow<PendingConfirmation?> = _pendingConfirmation.asStateFlow()

    private val _overlayHighlight = MutableStateFlow<OverlayHighlight?>(null)
    val overlayHighlight: StateFlow<OverlayHighlight?> = _overlayHighlight.asStateFlow()

    private val _wakeWordRunning = MutableStateFlow(false)
    val wakeWordRunning: StateFlow<Boolean> = _wakeWordRunning.asStateFlow()

    private val _wakeWordStatus = MutableStateFlow("STANDBY")
    val wakeWordStatus: StateFlow<String> = _wakeWordStatus.asStateFlow()

    private val _overlayRunning = MutableStateFlow(false)
    val overlayRunning: StateFlow<Boolean> = _overlayRunning.asStateFlow()

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected.asStateFlow()

    fun setWakeWordState(running: Boolean, status: String) {
        _wakeWordRunning.value = running
        _wakeWordStatus.value = status
    }

    fun setOverlayRunning(running: Boolean) {
        _overlayRunning.value = running
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _accessibilityConnected.value = connected
    }

    fun onAgentStarted(task: String, mode: Mode) {
        val first = AgentStep(
            id = stepSeq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            kind = AgentStepKind.STATUS,
            text = "Started [${mode.title.uppercase()}]: $task"
        )
        _agentState.value = AgentUiState(
            running = true,
            mode = mode,
            activeTask = task,
            latestMessage = first.text,
            steps = listOf(first)
        )
    }

    fun recordAgentStep(kind: AgentStepKind, text: String) {
        if (text.isBlank()) return
        val step = AgentStep(
            id = stepSeq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            kind = kind,
            text = text
        )
        val current = _agentState.value
        _agentState.value = current.copy(
            latestMessage = text,
            steps = (current.steps + step).takeLast(40)
        )
    }

    fun onAgentFinished(summary: String, isError: Boolean) {
        val step = AgentStep(
            id = stepSeq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            kind = if (isError) AgentStepKind.ERROR else AgentStepKind.DONE,
            text = summary
        )
        val current = _agentState.value
        _agentState.value = current.copy(
            running = false,
            latestMessage = summary,
            steps = (current.steps + step).takeLast(40)
        )
        cancelPendingConfirmation()
    }

    fun clearAgentTimeline() {
        val current = _agentState.value
        if (!current.running) {
            _agentState.value = AgentUiState(mode = current.mode)
        }
    }

    /** Releases transient UI buffers when Android reports low memory or UI hidden. */
    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            _overlayHighlight.value = null
        }
        val current = _agentState.value
        val limit = if (aggressive) 8 else 20
        if (current.steps.size > limit) {
            _agentState.value = current.copy(steps = current.steps.takeLast(limit))
        }
    }

    fun emitHighlight(
        left: Int,
        top: Int,
        width: Int,
        height: Int,
        label: String,
        isRisky: Boolean = false,
        durationMs: Long = 1800L
    ) {
        if (width <= 0 || height <= 0) return
        _overlayHighlight.value = OverlayHighlight(
            id = highlightSeq.getAndIncrement(),
            left = left,
            top = top,
            width = width,
            height = height,
            label = label.take(64),
            isRisky = isRisky,
            durationMs = durationMs.coerceIn(400L, 6000L)
        )
    }

    fun clearHighlight() {
        _overlayHighlight.value = null
    }

    /**
     * Blocks the agent worker thread until the user approves or denies a risky action
     * (either from the in-app HUD or the floating overlay), failing closed on timeout.
     */
    fun requestConfirmation(question: String, reason: String, timeoutSeconds: Long = 30L): Boolean {
        val req = PendingConfirmation(
            id = confirmSeq.getAndIncrement(),
            question = question,
            reason = reason,
            expiresAtMs = System.currentTimeMillis() + timeoutSeconds * 1000L
        )
        recordAgentStep(AgentStepKind.CONFIRM, "Awaiting confirmation: $question")
        _pendingConfirmation.value = req
        return try {
            val allowed = req.awaitDecision(timeoutSeconds)
            recordAgentStep(
                if (allowed) AgentStepKind.STATUS else AgentStepKind.BLOCKED,
                if (allowed) "User approved once: $question" else "Action denied or timed out."
            )
            allowed
        } finally {
            if (_pendingConfirmation.value?.id == req.id) {
                _pendingConfirmation.value = null
            }
        }
    }

    fun resolveConfirmation(id: Long, allow: Boolean) {
        val current = _pendingConfirmation.value
        if (current != null && current.id == id) {
            current.resolve(allow)
        }
    }

    fun cancelPendingConfirmation() {
        _pendingConfirmation.value?.resolve(false)
        _pendingConfirmation.value = null
    }
}

package com.jarvis.android

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.jarvis.android.actioncore.AgentEvent
import com.jarvis.android.actioncore.Command
import com.jarvis.android.actioncore.Device
import com.jarvis.android.actioncore.Element
import com.jarvis.android.actioncore.ExecResult
import com.jarvis.android.actioncore.Frame
import com.jarvis.android.actioncore.Mode
import com.jarvis.android.actioncore.ScreenReader
import com.jarvis.android.actioncore.Verdict
import com.jarvis.android.actioncore.confirmQuestion
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * JARVIS adapter for the Action Android / Freefall automation core.
 * - Reads visible non-password UI labels via Accessibility (only when the user starts a task).
 * - Optionally captures a downscaled JPEG screenshot (API 30+, low-RAM safe) when Vision Mode is ON.
 * - Highlights targeted elements with a click-through reticle when the floating overlay is active.
 * - Supports ACTION_IME_ENTER (API 30+) gated by SafetyGate.
 * - Pauses for explicit user confirmation on risky actions (fail-closed on deny or timeout).
 */
internal class JarvisActionDevice(
    private val service: AccessibilityService,
    private val visionEnabled: Boolean = false
) : Device {
    private val main = Handler(Looper.getMainLooper())
    private val reader = ScreenReader(service)
    @Volatile private var latestNodes: Map<Int, AccessibilityNodeInfo> = emptyMap()

    private fun readScreenSize(): Pair<Int, Int> {
        val wm = service.getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels.coerceAtLeast(1) to metrics.heightPixels.coerceAtLeast(1)
        }
    }

    /**
     * Low-RAM-safe screenshot capture for 4 GB devices (Android 11+ / API 30+).
     * Downscales to max 540px wide, compresses JPEG quality 55, and recycles bitmaps immediately.
     */
    private fun captureCompactJpeg(): ByteArray {
        if (!visionEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ByteArray(0)
        var jpeg = ByteArray(0)
        val latch = CountDownLatch(1)
        runCatching {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        var hwBitmap: Bitmap? = null
                        var softBitmap: Bitmap? = null
                        var scaled: Bitmap? = null
                        try {
                            hwBitmap = Bitmap.wrapHardwareBuffer(
                                screenshot.hardwareBuffer,
                                screenshot.colorSpace
                            )
                            screenshot.hardwareBuffer.close()
                            if (hwBitmap != null) {
                                softBitmap = hwBitmap.copy(Bitmap.Config.RGB_565, false)
                                val targetW = 540
                                val outBmp = if (softBitmap.width > targetW) {
                                    val ratio = targetW.toFloat() / softBitmap.width.toFloat()
                                    val targetH = (softBitmap.height * ratio).toInt().coerceAtLeast(1)
                                    scaled = Bitmap.createScaledBitmap(softBitmap, targetW, targetH, true)
                                    scaled
                                } else {
                                    softBitmap
                                }
                                val baos = ByteArrayOutputStream()
                                outBmp.compress(Bitmap.CompressFormat.JPEG, 55, baos)
                                jpeg = baos.toByteArray()
                            }
                        } catch (_: Throwable) {
                            jpeg = ByteArray(0)
                        } finally {
                            scaled?.takeIf { it !== softBitmap }?.recycle()
                            softBitmap?.recycle()
                            hwBitmap?.recycle()
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                }
            )
        }.onFailure { latch.countDown() }
        latch.await(2500L, TimeUnit.MILLISECONDS)
        return jpeg
    }

    override fun capture(seq: Int): Frame? {
        val (width, height) = readScreenSize()
        val result = onMain { reader.read(width, height, 1.0) } ?: return null
        latestNodes = result.nodes
        val jpeg = if (visionEnabled) captureCompactJpeg() else ByteArray(0)
        return Frame(
            jpeg = jpeg,
            width = width,
            height = height,
            screenWidth = width,
            screenHeight = height,
            table = result.table,
            app = result.app,
            focused = result.focused,
            keyboard = result.keyboard,
            seq = seq
        )
    }

    private fun highlightElement(el: Element?, label: String, risky: Boolean = false) {
        if (el == null) return
        JarvisRuntime.emitHighlight(
            left = el.x,
            top = el.y,
            width = el.w,
            height = el.h,
            label = label,
            isRisky = risky
        )
    }

    override fun execute(cmd: Command, frame: Frame, mode: Mode, planNumber: Int): ExecResult {
        val targetElement = cmd.element ?: when (cmd.verb) {
            "tap", "long", "point_at", "circle", "box" -> frame.table?.hit(cmd.x, cmd.y)
            else -> null
        }

        when (cmd.verb) {
            "el_press", "el_long", "el_type", "el_focus", "el_scroll", "el_point", "el_box",
            "tap", "long", "point_at", "circle", "box" -> {
                val badge = when (mode) {
                    Mode.DRY_RUN -> "PLAN #$planNumber: ${cmd.describe()}"
                    Mode.GUIDE -> cmd.text.ifBlank { cmd.describe() }
                    Mode.ACT -> cmd.describe()
                }
                if (targetElement != null) {
                    highlightElement(targetElement, badge, risky = false)
                } else if (cmd.x > 0 || cmd.y > 0) {
                    JarvisRuntime.emitHighlight(
                        left = (cmd.x - 42).coerceAtLeast(0),
                        top = (cmd.y - 42).coerceAtLeast(0),
                        width = 84,
                        height = 84,
                        label = badge
                    )
                }
                JarvisRuntime.recordAgentStep(AgentStepKind.HIGHLIGHT, badge)
            }
        }

        if (mode != Mode.ACT) return ExecResult.OK

        return onMain {
            val node = when (cmd.verb) {
                "el_press", "el_long", "el_type", "el_focus", "el_scroll" -> latestNodes[cmd.el]
                else -> null
            }
            when (cmd.verb) {
                "open" -> {
                    val result = JarvisAppCommandRouter.execute(service, "open ${cmd.text}")
                    if (result.launched) ExecResult.OK else ExecResult.fail(result.message)
                }
                "press" -> performKey(cmd.key)
                "tap" -> {
                    val target = frame.table?.hit(cmd.x, cmd.y)
                    val targetNode = target?.let { latestNodes[it.id] }
                    if (targetNode != null) click(targetNode, cmd.count)
                    else gesture(cmd.x, cmd.y, cmd.x, cmd.y, 80L)
                }
                "long" -> gesture(cmd.x, cmd.y, cmd.x, cmd.y, cmd.ms.toLong())
                "swipe", "drag" -> gesture(cmd.x, cmd.y, cmd.x2, cmd.y2, cmd.ms.toLong())
                "scroll" -> gesture(cmd.x, cmd.y, cmd.x - cmd.dx, cmd.y - cmd.dy, 420L)
                "type" -> {
                    val focused = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        ?: return@onMain ExecResult.fail("No focused text field.")
                    if (focused.isPassword) return@onMain ExecResult.fail("Typing into password fields is blocked.")
                    if (!focused.isEditable) return@onMain ExecResult.fail("The focused control is not an editable field.")
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, cmd.text)
                    }
                    if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) ExecResult.OK
                    else ExecResult.fail("Android rejected text entry.")
                }
                "el_press" -> if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) ExecResult.OK else ExecResult.fail("Element is no longer available.")
                "el_long" -> if (node?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true) ExecResult.OK else ExecResult.fail("Element is no longer available.")
                "el_type" -> {
                    if (node == null || node.isPassword || !node.isEditable) ExecResult.fail("Target is not a safe editable field.")
                    else {
                        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, cmd.text) }
                        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) ExecResult.OK
                        else ExecResult.fail("Android rejected text entry.")
                    }
                }
                "el_focus" -> if (node?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true) ExecResult.OK else ExecResult.fail("Could not focus that field.")
                "el_scroll" -> {
                    val action = if (cmd.dy >= 0) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    if (node?.performAction(action) == true) ExecResult.OK else ExecResult.fail("That element cannot scroll.")
                }
                "clear" -> {
                    JarvisRuntime.clearHighlight()
                    ExecResult.OK
                }
                "wait", "say", "note", "done", "answer", "point_at", "el_point", "circle", "arrow", "box", "el_box", "label", "step" -> ExecResult.OK
                else -> ExecResult.fail("Unsupported automation command: ${cmd.verb}")
            }
        } ?: ExecResult.fail("Android accessibility action timed out.")
    }

    private fun click(node: AccessibilityNodeInfo, count: Int): ExecResult {
        repeat(count.coerceIn(1, 3)) {
            if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return ExecResult.fail("Android rejected the tap.")
        }
        return ExecResult.OK
    }

    private fun performKey(key: String): ExecResult {
        if (key == "enter") {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                return ExecResult.fail("IME Enter requires Android 11+.")
            }
            val focused = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: return ExecResult.fail("No focused input field for Enter.")
            if (focused.isPassword) return ExecResult.fail("Submitting password fields automatically is blocked.")
            val ok = focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            return if (ok) ExecResult.OK else ExecResult.fail("Focused field rejected IME Enter — tap the on-screen Search/Submit button instead.")
        }
        val action = when (key) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quicksettings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            else -> return ExecResult.fail("Unsupported key.")
        }
        return if (service.performGlobalAction(action)) ExecResult.OK else ExecResult.fail("Android rejected the navigation action.")
    }

    private fun gesture(x1: Int, y1: Int, x2: Int, y2: Int, duration: Long): ExecResult {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val done = CountDownLatch(1)
        var completed = false
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration.coerceIn(40L, 5_000L)))
            .build()
        val accepted = service.dispatchGesture(description, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                completed = true
                done.countDown()
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                done.countDown()
            }
        }, main)
        if (!accepted) return ExecResult.fail("Android rejected the gesture.")
        done.await(6, TimeUnit.SECONDS)
        return if (completed) ExecResult.OK else ExecResult.fail("Gesture did not complete.")
    }

    override fun confirm(cmd: Command, verdict: Verdict): Boolean {
        val question = confirmQuestion(cmd, verdict)
        highlightElement(cmd.element, "CONFIRM REQUIRED", risky = true)
        return JarvisRuntime.requestConfirmation(question, verdict.reason, timeoutSeconds = 30L)
    }

    override fun crop(frame: Frame, x: Int, y: Int, w: Int, h: Int): ByteArray? = null

    override fun settle(cmd: Command) {
        Thread.sleep(320L)
    }

    override fun event(e: AgentEvent) {
        val (kind, message) = when (e) {
            is AgentEvent.Status -> AgentStepKind.STATUS to e.text
            is AgentEvent.Planned -> AgentStepKind.PLAN to "Plan #${e.n}: ${e.cmd.describe()}"
            is AgentEvent.Ran -> AgentStepKind.EXEC to "Executed: ${e.cmd.describe()}"
            is AgentEvent.Refused -> AgentStepKind.BLOCKED to "Blocked: ${e.why}"
            is AgentEvent.Said -> AgentStepKind.SPEAK to e.text
            is AgentEvent.Answer -> AgentStepKind.SPEAK to e.text
            is AgentEvent.Log -> AgentStepKind.STATUS to e.text
            is AgentEvent.Finished -> {
                val summary = "Automation ${e.result.status}: ${e.result.summary.ifBlank { e.result.error }}".trim()
                val isErr = e.result.status.lowercase() in setOf("error", "failed")
                JarvisRuntime.onAgentFinished(summary, isErr)
                service.sendBroadcast(
                    Intent(ACTION_AGENT_EVENT)
                        .setPackage(service.packageName)
                        .putExtra(EXTRA_AGENT_MESSAGE, summary)
                )
                return
            }
        }
        JarvisRuntime.recordAgentStep(kind, message)
        service.sendBroadcast(
            Intent(ACTION_AGENT_EVENT)
                .setPackage(service.packageName)
                .putExtra(EXTRA_AGENT_MESSAGE, message)
        )
    }

    private fun <T> onMain(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return runCatching(block).getOrNull()
        var result: T? = null
        val latch = CountDownLatch(1)
        main.post {
            result = runCatching(block).getOrNull()
            latch.countDown()
        }
        return if (latch.await(5, TimeUnit.SECONDS)) result else null
    }

    companion object {
        const val ACTION_AGENT_EVENT = "com.jarvis.android.ACTION_AGENT_EVENT"
        const val EXTRA_AGENT_MESSAGE = "agent_message"
    }
}

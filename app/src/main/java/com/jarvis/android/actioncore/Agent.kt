package com.jarvis.android.actioncore

import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/** Dry run plans and shows every step and posts nothing (the default). Act taps and types. Guide explains and points, never acts. */
enum class Mode(val id: String, val title: String) {
    DRY_RUN("dry-run", "Dry run"),
    ACT("act", "Act"),
    GUIDE("guide", "Guide");

    companion object {
        fun of(id: String?): Mode = entries.firstOrNull { it.id == id } ?: DRY_RUN
    }
}

class ProviderException(message: String) : Exception(message)

/** A model that streams plain text. Adapters call `onText` with each delta as it arrives. */
interface Provider {
    val name: String
    /** How it writes X Y: pixels, or a 0-1000 grid. */
    val space: String
    fun stream(system: String, user: String, images: List<ByteArray>, maxTokens: Int, cancel: AtomicBoolean, onText: (String) -> Unit)
}

data class ExecResult(val ok: Boolean, val error: String = "") {
    companion object {
        val OK = ExecResult(true)
        fun fail(why: String) = ExecResult(false, why)
    }
}

sealed class AgentEvent {
    data class Status(val text: String) : AgentEvent()
    data class Planned(val cmd: Command, val n: Int) : AgentEvent()
    data class Ran(val cmd: Command) : AgentEvent()
    data class Refused(val cmd: Command?, val raw: String, val why: String) : AgentEvent()
    data class Said(val text: String) : AgentEvent()
    data class Answer(val text: String) : AgentEvent()
    data class Log(val text: String) : AgentEvent()
    data class Finished(val result: RunResult) : AgentEvent()
}

data class RunResult(val status: String, val summary: String = "", val error: String = "", val commands: Int = 0, val turns: Int = 0)

/** What the agent needs from the phone. The Android implementation is AndroidDevice. */
interface Device {
    /** A fresh screenshot with the element table, or null. */
    fun capture(seq: Int): Frame?
    /** Run one command. In dry run and guide only show it. */
    fun execute(cmd: Command, frame: Frame, mode: Mode, planNumber: Int): ExecResult
    /** Ask the user; false when they decline or do not answer. */
    fun confirm(cmd: Command, verdict: Verdict): Boolean
    /** A region of the newest screenshot at full resolution, as JPEG. */
    fun crop(frame: Frame, x: Int, y: Int, w: Int, h: Int): ByteArray?
    /** Wait (bounded) until the screen reacts to the last action. */
    fun settle(cmd: Command)
    fun event(e: AgentEvent)
}

data class AgentConfig(
    val mode: Mode = Mode.DRY_RUN,
    val maxTurns: Int = 15,
    val maxSeconds: Int = 240,
    val maxTokens: Int = 1000,
    val language: String = "",
    val confirmations: Boolean = true,
)

/**
 * The planner loop (Android port of Freefall's brain/loop.py): screenshot,
 * element table and context go to the model; each command line the model
 * writes goes through the safety gate and runs the moment it is complete,
 * while the model keeps writing.
 */
class Agent(
    private val provider: Provider,
    private val device: Device,
    private val cfg: AgentConfig,
    /** Earlier requests of this session and how they ended, for follow-ups. */
    private val history: List<String> = emptyList(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    val stopped = AtomicBoolean(false)
    @Volatile var stopReason: String = ""
    private val gate = SafetyGate(cfg.confirmations)
    private val space = provider.space

    private val confirmed = ArrayList<String>()
    // Written by the stream (rejected lines) and the dispatcher (refusals) at once.
    private var feedback: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val notes = ArrayList<String>()
    private val said = ArrayList<String>()
    private val extraImages = ArrayList<ByteArray>()
    @Volatile private var doneSummary: String? = null
    @Volatile private var declined: Command? = null
    private var planNumber = 0
    private var task = ""

    // Repeat detection: the same actions as last turn on an unchanged screen.
    private var prevActions: List<String> = emptyList()
    private var repeatStreak = 0
    private var turnActions = ArrayList<String>()
    private var repeatBlocked = 0

    // What the turn did (Guide ends when it showed something).
    private var turnVerbs = HashSet<String>()

    /** The last scroll that ran: (time, dx, dy), for "again". */
    var lastScroll: Triple<Long, Int, Int>? = null
        private set

    /** The running turn's model stream: stop closes it at once. */
    @Volatile private var currentCancel: AtomicBoolean? = null

    fun stop(reason: String) {
        stopReason = reason
        stopped.set(true)
        currentCancel?.set(true)
    }

    private fun log(s: String) = device.event(AgentEvent.Log(s))

    fun run(task: String): RunResult {
        val r = try {
            runInner(task)
        } catch (e: Exception) {
            RunResult("error", error = e.message ?: e.javaClass.simpleName)
        }
        device.event(AgentEvent.Finished(r))
        return r
    }

    private fun runInner(task: String): RunResult {
        this.task = task
        val start = clock()
        var turn = 0
        var commands = 0
        var prevFrame: Frame? = null

        // Instant commands: no model call for "scroll down", "go back", "open Chrome".
        val first = device.capture(0) ?: return RunResult("error", error = "no screenshot (is the Action accessibility service on?)")
        val instant = if (cfg.mode == Mode.GUIDE) null else Instant.match(task, first.width, first.height, lastScroll, clock())
        if (instant != null) {
            log("instant: ${instant.joinToString("; ")}")
            val parser = LineParser(first.width, first.height, PIXELS, first.table)
            val parsed = instant.flatMap { parser.feed(it + "\n") }
            for (p in parsed) {
                if (stopped.get()) return RunResult("stopped", stopReason)
                if (p is Rejected) return RunResult("error", error = "${p.raw}: ${p.reason}")
                if (dispatch(p as Command, first)) commands++
                if (declined != null) return RunResult("declined", "You declined: ${declined!!.describe()}", commands = commands)
            }
            return RunResult("done", if (cfg.mode == Mode.DRY_RUN) "planned: ${instant.joinToString("; ")}" else instant.joinToString("; "), commands = commands)
        }

        var frame: Frame? = first
        while (turn < cfg.maxTurns) {
            if (stopped.get()) return RunResult("stopped", stopReason, commands = commands, turns = turn)
            if ((clock() - start) / 1000 > cfg.maxSeconds) return RunResult("timeout", "stopped after ${cfg.maxSeconds} s", commands = commands, turns = turn)
            turn++
            val f = frame ?: device.capture(turn) ?: return RunResult("error", error = "no screenshot", commands = commands, turns = turn)
            frame = null
            val moved = f.changedFrom(prevFrame)
            prevFrame = f
            turnVerbs = HashSet()
            turnActions = ArrayList()
            repeatBlocked = 0
            val n = turn(turn, f)
            commands += n
            if (stopped.get()) return RunResult("stopped", stopReason, commands = commands, turns = turn)
            declined?.let { return RunResult("declined", "You declined: ${it.describe()}", commands = commands, turns = turn) }
            if (cfg.mode == Mode.GUIDE && turnVerbs.any { it in Verbs.DRAW || it == "say" } && (doneSummary != null || "inspect" !in turnVerbs)) {
                return RunResult("done", doneSummary?.ifBlank { null } ?: said.lastOrNull() ?: "answered", commands = commands, turns = turn)
            }
            doneSummary?.let { return RunResult("done", it.ifBlank { "done" }, commands = commands, turns = turn) }
            if ("say" in turnVerbs && turnVerbs.all { it in setOf("say", "note") }) {
                // The model needs the user. Another turn would only ask again.
                return RunResult("asked", said.lastOrNull() ?: "", commands = commands, turns = turn)
            }
            if (afterRepeat(moved)) {
                return RunResult("stuck", "The same actions kept repeating without changing the screen.", commands = commands, turns = turn)
            }
        }
        return RunResult("max_turns", "Stopped after ${cfg.maxTurns} turns.", commands = commands, turns = turn)
    }

    /** True when the turn only tried to repeat itself again: the run is stuck. */
    private fun afterRepeat(moved: Boolean): Boolean {
        val acts = turnActions
        if (acts.isEmpty()) return false
        if (acts == prevActions && !moved) repeatStreak++ else repeatStreak = 0
        prevActions = ArrayList(acts)
        if (repeatBlocked > 0 && repeatBlocked == acts.size) return true
        if (repeatStreak == 1) {
            feedback.add(
                "You wrote exactly the same actions as last turn: ${acts.joinToString("; ")}. They did not finish the task. " +
                    "Do something different, or say what is blocking you. The same actions again will be skipped.",
            )
        }
        return false
    }

    /** One planner turn. Returns the number of commands that ran (or were planned). */
    private fun turn(turn: Int, frame: Frame): Int {
        val table = frame.table?.takeIf { !it.isEmpty() }
        val system = Prompt.system(space, elements = table != null, guide = cfg.mode == Mode.GUIDE, language = cfg.language)
        val user = Prompt.context(task, frame, turn, cfg.maxTurns, confirmed, ArrayList(feedback), notes, history, space, cfg.mode)
        feedback = Collections.synchronizedList(ArrayList())
        val images = listOf(frame.jpeg) + extraImages
        extraImages.clear()
        device.event(AgentEvent.Status("Thinking… (turn $turn)"))
        log("turn $turn: ${frame.width}x${frame.height}, ${frame.jpeg.size / 1024} KB, ${table?.size ?: 0} elements -> ${provider.name}")

        val parser = LineParser(frame.width, frame.height, space, table)
        val queue = LinkedBlockingQueue<Any>()
        val end = Any()
        var ran = 0
        var accepted = 0
        var doneQueued = false
        val cancel = AtomicBoolean(stopped.get())
        currentCancel = cancel

        val dispatcher = Thread {
            while (true) {
                val item = queue.take()
                if (item === end) break
                val cmd = item as Command
                if (stopped.get() || declined != null) continue
                if (dispatch(cmd, frame)) ran++
                if (declined != null) cancel.set(true)
            }
        }
        dispatcher.isDaemon = true
        dispatcher.start()

        fun handle(parsed: List<Parsed>) {
            for (p in parsed) {
                if (doneQueued) {
                    log("ignored after done: ${p.raw}")
                    continue
                }
                when (p) {
                    is Rejected -> {
                        log("rejected: ${p.raw} (${p.reason})")
                        feedback.add("rejected '${p.raw}': ${p.reason}")
                        device.event(AgentEvent.Refused(null, p.raw, p.reason))
                    }
                    is Command -> {
                        accepted++
                        log("cmd $turn.$accepted  ${p.raw}")
                        queue.put(p)
                        if (p.verb == "done") doneQueued = true
                    }
                }
            }
        }

        try {
            provider.stream(system, user, images, cfg.maxTokens, cancel) { chunk ->
                if (stopped.get()) cancel.set(true)
                if (!cancel.get()) handle(parser.feed(chunk))
            }
            if (!stopped.get() && !cancel.get()) handle(parser.flush())
        } catch (e: Exception) {
            queue.put(end)
            dispatcher.join(15_000)
            if (stopped.get()) return ran
            throw ProviderException("model error: ${e.message ?: e.javaClass.simpleName}")
        }
        queue.put(end)
        // Wait for the commands to finish (a confirmation can take a while).
        while (dispatcher.isAlive && !stopped.get()) dispatcher.join(200)
        if (accepted == 0) {
            feedback.add("Your last reply had no valid command lines. Reply with commands only.")
            if (parser.prose.isNotEmpty()) log("model prose (ignored): ${parser.prose.last().take(160)}")
        }
        if (cfg.mode == Mode.ACT && turnVerbs.any { it in Verbs.MUTATING }) device.settle(Command("settle", "settle"))
        return ran
    }

    /** Gate and run one command. Returns true when it ran (or, in dry run, was planned). */
    private fun dispatch(cmd: Command, frame: Frame): Boolean {
        if (stopped.get()) return false
        turnVerbs.add(cmd.verb)
        // Guide never acts: anything outside its verbs is refused here, whatever the model wrote.
        if (cfg.mode == Mode.GUIDE && cmd.verb !in Verbs.GUIDE) {
            refuse(cmd, "Guide mode never acts: answer, point and draw; the user does the steps")
            return false
        }
        when (cmd.verb) {
            "say" -> {
                said.add(cmd.text)
                device.event(AgentEvent.Said(cmd.text))
                return true
            }
            "note" -> {
                notes.add(cmd.text)
                return true
            }
            "done" -> {
                doneSummary = cmd.text
                return true
            }
            "wait" -> {
                if (cfg.mode == Mode.ACT) sleep(cmd.ms.toLong())
                confirmed.add(cmd.raw)
                return true
            }
            "inspect" -> {
                val x = cmd.x.coerceIn(0, frame.width - 1)
                val y = cmd.y.coerceIn(0, frame.height - 1)
                val w = cmd.w.coerceAtMost(frame.width - x)
                val h = cmd.h.coerceAtMost(frame.height - y)
                val img = device.crop(frame, x, y, w, h)
                if (img != null) {
                    extraImages.add(img)
                    feedback.add("The next image after the screenshot is the zoomed region ${cmd.raw}.")
                } else {
                    feedback.add("inspect failed: no screenshot to crop")
                }
                return true
            }
        }
        if (cmd.verb in Verbs.MUTATING) {
            // A third copy of the same actions on an unchanged screen is skipped.
            val i = turnActions.size
            turnActions.add(cmd.asWritten)
            if (repeatStreak >= 1 && turnActions == prevActions.take(i + 1)) {
                repeatBlocked++
                refuse(cmd, "skipped: the same actions already ran twice without effect")
                return false
            }
        }
        // Safety gate.
        if (cmd.verb in Verbs.MUTATING) {
            val targets = targetsOf(cmd, frame)
            val v = gate.assess(cmd, task, confirmed, targets)
            if (v.action == "deny") {
                refuse(cmd, "denied: ${v.reason}")
                return false
            }
            if (v.action == "confirm") {
                if (cfg.mode == Mode.DRY_RUN) {
                    log("would ask first: ${cmd.describe()} (${v.reason})")
                    feedback.add("${cmd.raw}: the user would be asked to confirm this (${v.reason})")
                } else {
                    device.event(AgentEvent.Status("Waiting for you to confirm…"))
                    val ok = try {
                        device.confirm(cmd, v)
                    } catch (e: Exception) {
                        false
                    }
                    if (stopped.get()) return false
                    if (!ok) {
                        declined = cmd
                        log("declined: ${cmd.describe()}")
                        return false
                    }
                    log("confirmed by user: ${cmd.describe()}")
                }
            }
        }
        if (cmd.verb in Verbs.MUTATING || cmd.verb in Verbs.DRAW) planNumber++
        val res = try {
            device.execute(cmd, frame, cfg.mode, planNumber)
        } catch (e: Exception) {
            ExecResult.fail(e.message ?: e.javaClass.simpleName)
        }
        if (!res.ok) {
            log("failed: ${cmd.raw} (${res.error})")
            feedback.add("'${cmd.raw}' failed: ${res.error}")
            device.event(AgentEvent.Refused(cmd, cmd.raw, res.error))
            return false
        }
        if (cmd.verb == "answer") device.event(AgentEvent.Answer(cmd.text))
        if (cmd.verb in Verbs.MUTATING) {
            confirmed.add(cmd.raw)
            if (cmd.verb == "scroll") lastScroll = Triple(clock(), cmd.dx, cmd.dy)
            if (cfg.mode == Mode.DRY_RUN) device.event(AgentEvent.Planned(cmd, planNumber)) else device.event(AgentEvent.Ran(cmd))
            if (cfg.mode == Mode.ACT) device.settle(cmd)
        }
        return true
    }

    /** What a command lands on: its element, the element under a tap, or the focused field for typing and Enter. */
    private fun targetsOf(cmd: Command, frame: Frame): List<Element> {
        cmd.element?.let { return listOf(it) }
        val table = frame.table
        return when (cmd.verb) {
            "tap", "long" -> listOfNotNull(table?.hit(cmd.x, cmd.y))
            "drag" -> listOfNotNull(table?.hit(cmd.x2, cmd.y2) ?: table?.hit(cmd.x, cmd.y))
            "type" -> listOfNotNull(frame.focused)
            "press" -> if (cmd.key == "enter") listOfNotNull(frame.focused) else emptyList()
            else -> emptyList()
        }
    }

    private fun refuse(cmd: Command, why: String) {
        log("refused: ${cmd.raw} ($why)")
        feedback.add("'${cmd.raw}' was not run: $why")
        device.event(AgentEvent.Refused(cmd, cmd.raw, why))
    }

    private fun sleep(ms: Long) {
        val until = clock() + ms
        while (!stopped.get() && clock() < until) {
            try {
                Thread.sleep(minOf(100L, maxOf(1L, until - clock())))
            } catch (e: InterruptedException) {
                return
            }
        }
    }
}

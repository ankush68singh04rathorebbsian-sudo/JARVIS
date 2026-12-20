package com.jarvis.android.actioncore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class CoreTest {
    private fun cmd(line: String, w: Int = 540, h: Int = 1200, table: ElementTable? = null): Command {
        val p = parseLine(line, w, h, 0, table)
        assertTrue("expected a command for '$line', got $p", p is Command)
        return p as Command
    }

    private fun rejected(line: String, w: Int = 540, h: Int = 1200, table: ElementTable? = null): Rejected {
        val p = parseLine(line, w, h, 0, table)
        assertTrue("expected a rejection for '$line', got $p", p is Rejected)
        return p as Rejected
    }

    private fun table(vararg els: Element): ElementTable = ElementTable(LinkedHashMap(els.associateBy { it.id }))

    private val send = Element(1, "button", listOf("Send"), x = 480, y = 1100, w = 50, h = 50)
    private val field = Element(2, "textfield", listOf("Message"), x = 20, y = 1100, w = 440, h = 60, editable = true)
    private val list = Element(3, "list", listOf("Chats"), x = 0, y = 100, w = 540, h = 900, scrollable = true)
    private val pwd = Element(4, "textfield", listOf("Password"), x = 20, y = 300, w = 400, h = 60, editable = true, password = true)
    private val row = Element(5, "button", emptyList(), inner = "Mom  Hi there", x = 0, y = 200, w = 540, h = 100)

    // ------------------------------------------------------------ grammar
    @Test fun tapAndAliases() {
        assertEquals("tap", cmd("tap 10 20").verb)
        assertEquals("tap 10 20", cmd("click(10, 20)").raw)
        assertEquals(2, cmd("double 10 20").count)
        assertEquals("long", cmd("click 10 20 right").verb)
        assertEquals("long", cmd("long_press 10 20").verb)
        assertEquals("tap 5 6", cmd("- 1. `tap 5 6`").raw)
        assertEquals(3, cmd("tap 1 2 x3").count)
    }

    @Test fun boundsAndProse() {
        assertTrue(rejected("tap 600 20").reason.contains("outside"))
        assertNull(parseLine("Tap the button at the bottom", 540, 1200))
        assertNull(parseLine("Type the query into the box", 540, 1200))
        assertNull(parseLine("I will now open the app.", 540, 1200))
    }

    @Test fun strings() {
        assertEquals("hello \"you\"\nbye", cmd("type \"hello \\\"you\\\"\\nbye\"").text)
        assertEquals("Chrome", cmd("open “Chrome”").text)
        assertTrue(rejected("type \"unterminated").reason.contains("unterminated"))
        assertEquals("all set", cmd("done \"all set\"").text)
        assertEquals("1. Open\n2. Tap", cmd("answer \"1. Open\\n2. Tap\"").text)
    }

    @Test fun keys() {
        assertEquals("back", cmd("press back").key)
        assertEquals("enter", cmd("press return").key)
        assertEquals("recents", cmd("press Recent Apps").key)
        assertEquals("quicksettings", cmd("press quick settings").key)
        assertEquals("tap", cmd("press 100 200").verb)
        assertTrue(rejected("press ctrl+c").reason.contains("unknown key"))
    }

    @Test fun gestures() {
        val s = cmd("swipe 10 900 10 300")
        assertEquals(300, s.ms)
        assertEquals(800, cmd("swipe 10 900 10 300 800").ms)
        assertEquals(-240, cmd("scroll 270 600 0 -240").dy)
        assertTrue(rejected("scroll 270 600 0 0").reason.contains("non-zero"))
        assertEquals("drag", cmd("drag 1 2 3 4").verb)
        assertTrue(rejected("wait 20000").reason.contains("0-"))
    }

    @Test fun elementLines() {
        val t = table(send, field, list)
        assertEquals("el_press", cmd("press #1", table = t).verb)
        assertEquals("el_press", cmd("tap #1", table = t).verb)
        assertEquals("press #1", cmd("click #1", table = t).raw)
        val ty = cmd("type #2 \"hi\"", table = t)
        assertEquals("el_type", ty.verb)
        assertEquals("hi", ty.text)
        assertTrue(rejected("type #1 \"hi\"", table = t).reason.contains("not a text field"))
        assertEquals(1, cmd("scroll #3 down", table = t).dy)
        assertTrue(rejected("scroll #1 down", table = t).reason.contains("does not scroll"))
        assertTrue(rejected("press #9", table = t).reason.contains("no element"))
        assertTrue(rejected("press #1").reason.contains("no element table"))
        assertEquals("el_point", cmd("point #1 \"here\"", table = t).verb)
        assertEquals("Send", cmd("point #1", table = t).label)
    }

    @Test fun drawing() {
        assertEquals("box", cmd("highlight 10 10 100 50 \"Send\" color=red").verb)
        assertEquals("Send", cmd("box 10 10 100 50 \"Send\" @a keep").label)
        assertEquals(3, cmd("step 3 10 10 \"then this\"").k)
        assertEquals("arrow", cmd("arrow 1 2 30 40 \"go\"").verb)
        assertEquals("clear", cmd("clear").verb)
        assertEquals("box", cmd("ink box 1 2 3 4").verb)
    }

    @Test fun gridConversion() {
        val p = LineParser(540, 1200, NORM1000)
        val c = p.feed("tap 500 500\nbox 0 0 1000 1000\n").map { it as Command }
        assertEquals(270, c[0].x)
        assertEquals(600, c[0].y)
        assertEquals("tap 500 500", c[0].source)
        assertEquals(540, c[1].w)
        assertEquals(1200, c[1].h)
    }

    @Test fun streamingParser() {
        val p = LineParser(540, 1200)
        assertTrue(p.feed("tap 1").isEmpty())
        val got = p.feed("0 20\n```\npress back\n```\nThis is prose\ndone")
        assertEquals(listOf("tap 10 20", "press back"), got.map { it.raw })
        assertEquals("done", (p.flush().single() as Command).verb)
        assertTrue(p.prose.contains("This is prose"))
    }

    // ------------------------------------------------------------ safety
    @Test fun riskWords() {
        assertTrue(Risk.risky("Send"))
        assertTrue(Risk.risky("Delete selected"))
        assertTrue(Risk.risky("Ѕеnd")) // Cyrillic lookalikes
        assertTrue(Risk.risky("ＳＥＮＤ")) // fullwidth
        assertTrue(Risk.risky("s\u200Bend"))
        assertTrue(Risk.risky("पासवर्ड"))
        assertTrue(Risk.risky("Löschen"))
        assertFalse(Risk.risky("Postcard"))
        assertFalse(Risk.risky("Search"))
        assertFalse(Risk.risky("Settings"))
        assertTrue(Risk.BACKS_OUT.matches("Cancel"))
    }

    @Test fun gateFloorAndScore() {
        val gate = SafetyGate()
        val t = table(send, field, pwd, row)
        // A named risky element always asks.
        assertEquals("confirm", gate.assess(cmd("press #1", table = t), "open my chats").action)
        // An ordinary element in a send task does not.
        assertEquals("allow", gate.assess(cmd("press #2", table = t), "send Bob the report").action)
        // A tap on an unknown place in a send task asks (the task decides).
        assertEquals("confirm", gate.assess(cmd("tap 10 10"), "send Bob the report").action)
        assertEquals("allow", gate.assess(cmd("tap 10 10"), "open the weather").action)
        // Enter with no known focus asks; with an ordinary field in an ordinary task it does not.
        assertEquals("confirm", gate.assess(cmd("press enter"), "search for cats").action)
        assertEquals("allow", gate.assess(cmd("press enter"), "search for cats", targets = listOf(field)).action)
        assertEquals("confirm", gate.assess(cmd("press enter"), "send hi to mom", targets = listOf(field)).action)
        // Passwords ask.
        assertEquals("confirm", gate.assess(cmd("type #4 \"hunter2\"", table = t), "log me in").action)
        // Safe keys and scrolls never ask.
        assertEquals("allow", gate.assess(cmd("press back"), "delete the photo").action)
        assertEquals("allow", gate.assess(cmd("scroll 10 10 0 100"), "delete the photo").action)
        // Deny dangerous shell text.
        assertEquals("deny", gate.assess(cmd("type \"sudo rm -rf /\""), "x").action)
        assertEquals("deny", gate.assess(cmd("type \"r\\\\m -rf ~\""), "x").action)
        // Confirmations off: allow, deny still applies.
        val off = SafetyGate(confirmations = false)
        assertEquals("allow", off.assess(cmd("press #1", table = t), "x").action)
        assertEquals("deny", off.assess(cmd("type \"sudo reboot\""), "x").action)
    }

    @Test fun dialogFloor() {
        val ok = Element(7, "button", listOf("OK"), x = 0, y = 0, w = 10, h = 10, dialog = "Delete 3 photos? This cannot be undone.")
        val cancel = ok.copy(id = 8, names = listOf("Cancel"))
        val gate = SafetyGate()
        val t = table(ok, cancel)
        assertEquals("confirm", gate.assess(cmd("press #7", table = t), "tidy up").action)
        assertEquals("allow", gate.assess(cmd("press #8", table = t), "tidy up").action)
    }

    // ------------------------------------------------------------ instant
    @Test fun instantCommands() {
        assertEquals(listOf("open \"Chrome\""), Instant.match("open Chrome", 540, 1200))
        assertEquals(listOf("press back"), Instant.match("Go back", 540, 1200))
        assertEquals(listOf("press notifications"), Instant.match("open notifications", 540, 1200))
        assertEquals(listOf("scroll 270 600 0 360"), Instant.match("scroll down", 540, 1200))
        assertEquals(listOf("scroll 270 600 0 -120"), Instant.match("please scroll up a bit", 540, 1200))
        assertEquals(listOf("type \"hello there\""), Instant.match("type hello there", 540, 1200))
        assertNull(Instant.match("type a reply to Anna", 540, 1200))
        assertNull(Instant.match("open settings and turn on dark mode", 540, 1200))
        assertNull(Instant.match("again", 540, 1200))
        assertEquals(listOf("scroll 270 600 0 180"), Instant.match("a little more", 540, 1200, Triple(1000L, 0, 360), 2000L))
        assertNull(Instant.match("again", 540, 1200, Triple(1000L, 0, 360), 99_000L))
    }

    // ------------------------------------------------------------ prompt
    @Test fun prompt() {
        val p = Prompt.system(NORM1000, elements = true)
        assertTrue(p.contains("0-1000 grid"))
        assertTrue(p.contains("press #N"))
        assertTrue(p.startsWith("You are Action"))
        val g = Prompt.system(guide = true, language = "hi")
        assertTrue(g.contains("Guide mode"))
        assertTrue(g.contains("Hindi"))
        val f = Frame(ByteArray(1), 540, 1200, 1080, 2400, table(send), app = "Messages", focused = field)
        val c = Prompt.context("send hi", f, 1, 15, emptyList(), listOf("x"), mode = Mode.ACT)
        assertTrue(c.contains("#1 button \"Send\" @505,1125"))
        assertTrue(c.contains("App in front: \"Messages\""))
        assertFalse(c.contains("dry-run"))
    }

    // ------------------------------------------------------------ agent loop
    private class FakeDevice(val table: ElementTable? = null, val approve: Boolean = true) : Device {
        val ran = ArrayList<String>()
        val asked = ArrayList<String>()
        val events = ArrayList<AgentEvent>()
        var captures = 0
        override fun capture(seq: Int): Frame? {
            captures++
            return Frame(ByteArray(10), 540, 1200, 1080, 2400, table, thumb = IntArray(512) { captures % 2 })
        }
        override fun execute(cmd: Command, frame: Frame, mode: Mode, planNumber: Int): ExecResult {
            ran.add(cmd.raw)
            return ExecResult.OK
        }
        override fun confirm(cmd: Command, verdict: Verdict): Boolean {
            asked.add(cmd.raw)
            return approve
        }
        override fun crop(frame: Frame, x: Int, y: Int, w: Int, h: Int): ByteArray? = ByteArray(3)
        override fun settle(cmd: Command) {}
        override fun event(e: AgentEvent) {
            events.add(e)
        }
    }

    private class Scripted(vararg val turns: String) : Provider {
        override val name = "scripted"
        override val space = PIXELS
        var n = 0
        val users = ArrayList<String>()
        override fun stream(system: String, user: String, images: List<ByteArray>, maxTokens: Int, cancel: AtomicBoolean, onText: (String) -> Unit) {
            users.add(user)
            val text = turns.getOrElse(n++) { "say \"out of script\"\n" }
            for (c in text.chunked(5)) {
                if (cancel.get()) return
                onText(c)
            }
        }
    }

    @Test fun agentRunsAndFinishes() {
        val dev = FakeDevice(table(send, field))
        val model = Scripted("tap 10 10\ntype #2 \"hi\"\n", "press #1\ndone \"sent\"\ntap 1 1\n")
        val r = Agent(model, dev, AgentConfig(mode = Mode.ACT)).run("text mom hi")
        assertEquals("done", r.status)
        assertEquals("sent", r.summary)
        assertEquals(listOf("tap 10 10", "type #2 \"hi\"", "press #1"), dev.ran)
        assertEquals(listOf("press #1"), dev.asked) // the Send button asked first
        assertTrue(model.users[1].contains("Confirmed commands: tap 10 10; type #2 \"hi\""))
    }

    @Test fun agentDeclineStops() {
        val dev = FakeDevice(table(send), approve = false)
        val r = Agent(Scripted("press #1\ndone \"x\"\n"), dev, AgentConfig(mode = Mode.ACT)).run("say hi")
        assertEquals("declined", r.status)
        assertTrue(dev.ran.isEmpty())
    }

    @Test fun dryRunNeverAsks() {
        val dev = FakeDevice(table(send))
        val r = Agent(Scripted("press #1\ndone \"planned\"\n"), dev, AgentConfig(mode = Mode.DRY_RUN)).run("send it")
        assertEquals("done", r.status)
        assertTrue(dev.asked.isEmpty())
        assertEquals(listOf("press #1"), dev.ran)
    }

    @Test fun guideRefusesActions() {
        val dev = FakeDevice(table(send))
        val r = Agent(Scripted("tap 10 10\nanswer \"Tap Send\"\npoint #1 \"here\"\n"), dev, AgentConfig(mode = Mode.GUIDE)).run("how do I send?")
        assertEquals("done", r.status)
        assertEquals(listOf("answer \"Tap Send\"", "point #1 \"here\""), dev.ran)
    }

    @Test fun rejectedLinesBecomeFeedback() {
        val dev = FakeDevice()
        val model = Scripted("tap 9999 1\n", "done \"ok\"\n")
        Agent(model, dev, AgentConfig(mode = Mode.ACT)).run("x")
        assertTrue(model.users[1].contains("outside screenshot"))
    }

    @Test fun askedEndsRun() {
        val r = Agent(Scripted("say \"Which Bob?\"\n"), FakeDevice(), AgentConfig(mode = Mode.ACT)).run("call Bob")
        assertEquals("asked", r.status)
        assertEquals("Which Bob?", r.summary)
    }

    @Test fun instantSkipsModel() {
        val model = Scripted()
        val dev = FakeDevice()
        val r = Agent(model, dev, AgentConfig(mode = Mode.ACT)).run("scroll down")
        assertEquals("done", r.status)
        assertEquals(0, model.n)
        assertEquals(listOf("scroll 270 600 0 360"), dev.ran)
    }

    @Test fun stuckRepeats() {
        val dev = object : Device by FakeDevice() {
            override fun capture(seq: Int) = Frame(ByteArray(10), 540, 1200, 1080, 2400, thumb = IntArray(512))
        }
        val r = Agent(Scripted("tap 5 5\n", "tap 5 5\n", "tap 5 5\n", "tap 5 5\n"), dev, AgentConfig(mode = Mode.ACT)).run("x")
        assertEquals("stuck", r.status)
    }

    @Test fun demoModel() {
        val dev = FakeDevice(table(send))
        val r = Agent(Scripted("press #1\ndone \"ok\"\n"), dev, AgentConfig(mode = Mode.DRY_RUN)).run("anything at all here")
        assertEquals("done", r.status)
        assertEquals("press #1", dev.ran.first())
    }

    @Test fun elementsLinesAndHit() {
        val t = table(list, row, send)
        assertEquals(5, t.hit(10, 250)?.id)
        assertEquals(null, t.hit(10, 1050))
        assertTrue(t.lines(PIXELS, 540, 1200)[1].startsWith("#5 button \"Mom Hi there\""))
    }
}

package com.jarvis.android.actioncore

import kotlin.math.roundToInt

/*
 * Line-command grammar, incremental parser and validation (Android port of
 * Freefall's commands.py). One command per line; a line runs as soon as its
 * newline arrives.
 *
 *   tap X Y [x2]          long X Y [MS]          double X Y
 *   swipe X1 Y1 X2 Y2 [MS]                       drag X1 Y1 X2 Y2
 *   scroll X Y DX DY      type "text"            press KEY
 *   open "App"            wait MS                inspect X Y W H
 *   say "..."             note "..."             done "summary"
 *   press #N | tap #N | long #N | type #N "text" | focus #N | scroll #N down
 *   point X Y ["label"] | point #N ["label"]     (show, never act)
 *   box X Y W H ["label"] | box #N ["label"] | circle X Y R | arrow X1 Y1 X2 Y2 ["label"]
 *   label X Y "text" | step K X Y ["label"] | answer "text" | clear
 *
 * Coordinates are screenshot pixels (or a 0-1000 grid for Gemini models,
 * converted here). The parser is lenient with what models write: bullets,
 * numbering, backticks, code fences, commas between numbers, `tap(10, 20)`
 * and smart quotes. Lines that do not start with a verb are prose and ignored.
 */

const val PIXELS = "pixels"
const val NORM1000 = "norm1000"
const val GRID = 1000

const val MAX_WAIT_MS = 10_000
const val MAX_TYPE_CHARS = 2_000
const val MAX_OPEN_CHARS = 200
const val MAX_LABEL_CHARS = 120
const val MAX_ANSWER_CHARS = 4_000
const val MAX_GESTURE_MS = 5_000

sealed class Parsed {
    abstract val raw: String
    abstract val index: Int
}

data class Rejected(override val raw: String, val reason: String, override val index: Int = 0) : Parsed()

data class Command(
    val verb: String,
    override val raw: String,
    override val index: Int = 0,
    val x: Int = 0,
    val y: Int = 0,
    val x2: Int = 0,
    val y2: Int = 0,
    val w: Int = 0,
    val h: Int = 0,
    val r: Int = 0,
    val dx: Int = 0,
    val dy: Int = 0,
    val count: Int = 1,
    val ms: Int = 0,
    val k: Int = 0,
    val text: String = "",
    val key: String = "",
    val label: String = "",
    val el: Int = 0,
    val element: Element? = null,
    /** The line as the model wrote it, when `raw` was rewritten (grid coordinates). */
    val source: String? = null,
) : Parsed() {
    val asWritten: String get() = source ?: raw

    /** The line plus what an element id stands for: `press #12 (button "Send")`. */
    fun describe(): String = element?.let { "$raw (${it.describe()})" } ?: raw
}

object Verbs {
    val ACTION = setOf("tap", "long", "swipe", "drag", "scroll", "type", "press", "open")
    val ELEMENT_ACTION = setOf("el_press", "el_long", "el_type", "el_focus", "el_scroll")
    /** Commands that change the outside world. */
    val MUTATING = ACTION + ELEMENT_ACTION - setOf("el_focus")
    val DRAW = setOf("point_at", "el_point", "circle", "arrow", "box", "el_box", "label", "step", "answer", "clear")
    /** Everything Guide mode lets through; anything else is refused in code. */
    val GUIDE = setOf("say", "done", "note", "wait", "inspect") + DRAW
    /** Lines with screenshot coordinates (grid conversion, markers). */
    val COORD = setOf("tap", "long", "swipe", "drag", "scroll", "inspect", "point_at", "circle", "arrow", "box", "label", "step")
    val STRING = setOf("type", "say", "done", "note", "open", "answer")

    val ALL = setOf(
        "tap", "long", "double", "swipe", "drag", "scroll", "type", "press", "open", "wait", "inspect",
        "say", "note", "done", "focus", "point", "circle", "arrow", "box", "label", "step", "answer", "clear",
    )
    val ALIASES = mapOf(
        "click" to "tap", "touch" to "tap", "tap_at" to "tap",
        "doubletap" to "double", "double_tap" to "double", "doubleclick" to "double", "double_click" to "double",
        "longpress" to "long", "long_press" to "long", "longclick" to "long", "long_click" to "long",
        "hold" to "long", "rightclick" to "long", "right_click" to "long",
        "fling" to "swipe", "key" to "press", "keypress" to "press", "sleep" to "wait", "finish" to "done",
        "write" to "type", "launch" to "open", "highlight" to "box", "rect" to "box", "rectangle" to "box",
        "text" to "label", "ink" to "ink",
    )

    /** press KEY: Android keys (global actions and the focused field). */
    val KEYS = mapOf(
        "back" to "back", "home" to "home",
        "recents" to "recents", "recent" to "recents", "overview" to "recents", "app_switch" to "recents",
        "appswitch" to "recents", "recent_apps" to "recents",
        "notifications" to "notifications", "notification" to "notifications", "notification_shade" to "notifications",
        "quicksettings" to "quicksettings", "quick_settings" to "quicksettings",
        "enter" to "enter", "return" to "enter", "go" to "enter", "search" to "enter", "ime" to "enter",
        "delete" to "delete", "backspace" to "delete", "del" to "delete",
    )
}

private val PREFIX = Regex("^\\s*(?:[-*•>]+\\s*|\\d+[.)]\\s+|`+)?")
private const val NUM = "-?\\d+(?:\\.\\d+)?"
private val NUM_RE = Regex(NUM)
private val CALL = Regex("^([A-Za-z_]+)\\((.*)\\)\\s*;?$")
private val VERB_RE = Regex("^([A-Za-z_]+)\\b(.*)$", RegexOption.DOT_MATCHES_ALL)
private val ELEMENT_RE = Regex("^#(\\d{1,6})\\b(.*)$", RegexOption.DOT_MATCHES_ALL)
/** Drawing options Freefall accepts after a shape; Action ignores them. */
private val DRAW_OPTION = Regex("\\s+(?:@[\\w-]+|color=\\S+|width=\\d+|speed=\\w+|keep)(?=\\s|$)")

private fun smart(s: String): String = s
    .replace('“', '"').replace('”', '"').replace('„', '"').replace('‘', '\'').replace('’', '\'')

fun unquote(text: String): String {
    val s = text.trim()
    if (s.length >= 2 && s[0] == s[s.length - 1] && (s[0] == '"' || s[0] == '\'')) {
        val inner = s.substring(1, s.length - 1)
        val out = StringBuilder()
        var i = 0
        while (i < inner.length) {
            val ch = inner[i]
            if (ch == '\\' && i + 1 < inner.length) {
                when (val nxt = inner[i + 1]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    '"', '\'', '\\' -> out.append(nxt)
                    else -> out.append('\\').append(nxt)
                }
                i += 2
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }
    return s
}

/** True when `text` opens a quote that never closes (a cut-off line). */
fun unterminatedQuote(text: String): Boolean {
    val s = text.trim()
    if (s.isEmpty() || (s[0] != '"' && s[0] != '\'')) return false
    var i = 1
    while (i < s.length) {
        if (s[i] == '\\') {
            i += 2
            continue
        }
        if (s[i] == s[0]) return false
        i++
    }
    return true
}

private fun isQuoted(s: String): Boolean = s.length >= 2 && (s[0] == '"' || s[0] == '\'') && s[s.length - 1] == s[0]

private fun printable(s: String): Boolean = s.none { it.isISOControl() }

fun cleanLine(line: String): String {
    var s = smart(line).trim()
    // Bullets, numbering and backticks, also stacked: "- 1. `tap 5 6`".
    repeat(3) {
        val t = PREFIX.replaceFirst(s, "").trim()
        if (t == s) return@repeat
        s = t
    }
    s = s.trimEnd('`').trim()
    val m = CALL.matchEntire(s)
    if (m != null) s = m.groupValues[1] + " " + m.groupValues[2]
    return s
}

private fun nums(tokens: List<String>, n: Int): List<Int>? {
    if (tokens.size < n) return null
    val out = ArrayList<Int>(n)
    for (t in tokens.take(n)) {
        if (!NUM_RE.matches(t)) return null
        val v = t.toDouble()
        if (v < Int.MIN_VALUE || v > Int.MAX_VALUE) return null
        out.add(v.roundToInt())
    }
    return out
}

/** An optional quoted label after a shape: "" when absent, null when the tail is not one short quoted string. */
private fun labelOf(tail0: String): String? {
    var tail = DRAW_OPTION.replace(" " + tail0, "").trim()
    if (tail.startsWith(":")) tail = tail.substring(1).trim()
    if (tail.isEmpty()) return ""
    if (!isQuoted(tail)) return null
    val text = unquote(tail).split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    if (text.length > MAX_LABEL_CHARS || !printable(text)) return null
    return text
}

/**
 * Parse one line. Returns null for blank lines and prose. `elements`: the
 * element table the model was shown this turn; without it element lines are
 * rejected so the model falls back to coordinates.
 */
fun parseLine(line: String, width: Int? = null, height: Int? = null, index: Int = 0, elements: ElementTable? = null): Parsed? {
    val s = cleanLine(line)
    if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) return null
    val m = VERB_RE.matchEntire(s) ?: return null
    val verbWord = m.groupValues[1]
    val verbRaw = verbWord.lowercase()
    var verb = Verbs.ALIASES[verbRaw] ?: verbRaw
    var rest = m.groupValues[2].trim()
    if (verb == "ink") {
        // Freefall's `ink box ...` prefix: the shape follows.
        val sub = VERB_RE.matchEntire(rest) ?: return null
        val sv = sub.groupValues[1].lowercase()
        verb = Verbs.ALIASES[sv] ?: sv
        if (verb !in Verbs.DRAW && verb != "point") return null
        rest = sub.groupValues[2].trim()
    }
    if (verb !in Verbs.ALL) return null
    val raw = s
    fun bad(reason: String) = Rejected(raw, reason, index)
    fun inBounds(x: Int, y: Int): Boolean =
        if (width == null || height == null) x >= 0 && y >= 0 else x in 0 until width && y in 0 until height
    val capitalised = verbWord[0].isUpperCase()

    // ------------------------------------------------------------ element lines
    if (verb == "focus" || (verb in setOf("tap", "press", "long", "type", "point", "box", "scroll", "step") && rest.startsWith("#"))) {
        if (verb == "step") return bad("step takes coordinates: step K X Y \"label\"")
        val em = ELEMENT_RE.matchEntire(rest)
            ?: return if (capitalised) null else bad("$verb needs #N (an element id from the table)")
        val n = em.groupValues[1].toInt()
        val tail = em.groupValues[2].trim()
        if (n < 1) return bad("no element #$n in the table")
        if (elements == null) return bad("no element table this turn; use coordinates")
        val el = elements[n] ?: return bad("no element #$n in the table")
        return when (verb) {
            "point", "box" -> {
                val label = labelOf(tail) ?: return bad("$verb #N takes an optional quoted label: $verb #N \"label\"")
                val kind = if (verb == "point") "el_point" else "el_box"
                val line = "$verb #$n" + if (label.isNotEmpty()) " ${quote(label)}" else ""
                Command(kind, line, index, el = n, element = el, label = label.ifEmpty { oneLine(el.name(), MAX_LABEL_CHARS) },
                    source = if (raw != line) raw else null)
            }
            "tap", "press" -> {
                if (tail.isNotEmpty()) return bad("press #N takes no options; use coordinates for a double tap")
                if (!el.enabled) return bad("element #$n is disabled")
                Command("el_press", "press #$n", index, el = n, element = el, source = if (raw != "press #$n") raw else null)
            }
            "long" -> {
                if (tail.isNotEmpty()) return bad("long #N takes no options")
                if (!el.enabled) return bad("element #$n is disabled")
                Command("el_long", "long #$n", index, el = n, element = el, source = if (raw != "long #$n") raw else null)
            }
            "focus" -> {
                if (tail.isNotEmpty()) return bad("focus #N takes no options")
                Command("el_focus", "focus #$n", index, el = n, element = el, source = if (raw != "focus #$n") raw else null)
            }
            "scroll" -> {
                val dir = tail.lowercase().trim()
                val dy = when (dir) {
                    "down", "forward", "" -> 1
                    "up", "backward", "back" -> -1
                    else -> return bad("scroll #N takes up or down")
                }
                if (!el.scrollable) return bad("element #$n does not scroll; use scroll X Y DX DY")
                val line = "scroll #$n ${if (dy > 0) "down" else "up"}"
                Command("el_scroll", line, index, el = n, element = el, dy = dy, source = if (raw != line) raw else null)
            }
            else -> { // type #N "text"
                var t = tail
                if (t.startsWith(":")) t = t.substring(1).trim()
                if (!isQuoted(t)) return bad("type #N needs quoted text: type #N \"text\"")
                val text = unquote(t)
                if (text.isEmpty()) return bad("type needs text")
                if (text.length > MAX_TYPE_CHARS) return bad("type text longer than $MAX_TYPE_CHARS chars")
                if (!el.enabled) return bad("element #$n is disabled")
                if (!el.editable) return bad("element #$n is not a text field")
                val line = "type #$n ${quote(text)}"
                Command("el_type", line, index, el = n, element = el, text = text, source = if (raw != line) raw else null)
            }
        }
    }

    // ------------------------------------------------------------ string verbs
    if (verb in Verbs.STRING) {
        if (!isQuoted(rest) && capitalised) return null // "Type the query into..." is prose
        if (rest.startsWith(":")) rest = rest.substring(1).trim()
        if (unterminatedQuote(rest)) return bad("unterminated quoted string")
        val text = unquote(rest)
        when (verb) {
            "type" -> {
                if (text.isEmpty()) return bad("type needs text")
                if (text.length > MAX_TYPE_CHARS) return bad("type text longer than $MAX_TYPE_CHARS chars")
            }
            "open" -> if (text.isBlank() || text.length > MAX_OPEN_CHARS || !printable(text)) {
                return bad("open needs an app name (1-$MAX_OPEN_CHARS printable chars)")
            }
            "answer" -> {
                if (text.isBlank()) return bad("answer needs text")
                if (text.length > MAX_ANSWER_CHARS) return bad("answer longer than $MAX_ANSWER_CHARS chars")
            }
        }
        return Command(verb, raw, index, text = text)
    }

    val tokens = rest.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
    val looksNumeric = tokens.isNotEmpty() && NUM_RE.matches(tokens[0])

    when (verb) {
        "tap", "double" -> {
            val xy = nums(tokens, 2) ?: return if (looksNumeric) bad("$verb needs X Y") else null
            if (!inBounds(xy[0], xy[1])) return bad("point ${xy[0]},${xy[1]} outside screenshot")
            var count = if (verb == "double") 2 else 1
            var long = verbRaw == "rightclick" || verbRaw == "right_click"
            for (t in tokens.drop(2)) {
                val tl = t.lowercase()
                when {
                    tl == "left" -> {}
                    tl == "right" -> long = true
                    tl == "middle" -> return bad("there is no middle button on a phone")
                    Regex("x[1-3]").matches(tl) -> count = tl.substring(1).toInt()
                    else -> return bad("unknown tap option '$t'")
                }
            }
            if (long) return Command("long", "long ${xy[0]} ${xy[1]}", index, x = xy[0], y = xy[1], ms = 700, source = raw)
            val line = "tap ${xy[0]} ${xy[1]}" + if (count > 1) " x$count" else ""
            return Command("tap", line, index, x = xy[0], y = xy[1], count = count, source = if (raw != line) raw else null)
        }
        "long" -> {
            val xy = nums(tokens, 2) ?: return if (looksNumeric) bad("long needs X Y") else null
            if (!inBounds(xy[0], xy[1])) return bad("point ${xy[0]},${xy[1]} outside screenshot")
            var ms = 700
            if (tokens.size > 2) {
                val v = nums(tokens.drop(2), 1) ?: return bad("long X Y takes an optional duration in ms")
                if (v[0] !in 300..MAX_GESTURE_MS) return bad("long duration must be 300-$MAX_GESTURE_MS ms")
                ms = v[0]
            }
            return Command("long", raw, index, x = xy[0], y = xy[1], ms = ms)
        }
        "swipe", "drag" -> {
            val v = nums(tokens, 4) ?: return if (looksNumeric) bad("$verb needs X1 Y1 X2 Y2") else null
            if (!(inBounds(v[0], v[1]) && inBounds(v[2], v[3]))) return bad("$verb point outside screenshot")
            var ms = if (verb == "swipe") 300 else 600
            if (tokens.size > 4) {
                val d = nums(tokens.drop(4), 1) ?: return bad("$verb takes an optional duration in ms")
                if (d[0] !in 50..MAX_GESTURE_MS) return bad("$verb duration must be 50-$MAX_GESTURE_MS ms")
                ms = d[0]
            }
            return Command(verb, raw, index, x = v[0], y = v[1], x2 = v[2], y2 = v[3], ms = ms)
        }
        "scroll" -> {
            val v = nums(tokens, 4) ?: return if (looksNumeric) bad("scroll needs X Y DX DY") else bad("scroll needs X Y DX DY (or scroll #N down)")
            if (!inBounds(v[0], v[1])) return bad("scroll point outside screenshot")
            if (v[2] == 0 && v[3] == 0) return bad("scroll needs a non-zero DX or DY")
            return Command("scroll", raw, index, x = v[0], y = v[1], dx = v[2], dy = v[3])
        }
        "inspect" -> {
            val v = nums(tokens, 4) ?: return bad("inspect needs X Y W H")
            if (v[2] <= 0 || v[3] <= 0) return bad("inspect needs positive W H")
            return Command("inspect", raw, index, x = v[0], y = v[1], w = v[2], h = v[3])
        }
        "press" -> {
            if (tokens.isEmpty()) return bad("press needs a KEY: back, home, recents, notifications, quicksettings, enter, delete")
            if (looksNumeric) {
                // `press 120 340`: a tap at a place.
                val xy = nums(tokens, 2) ?: return bad("press needs a KEY or #N")
                if (!inBounds(xy[0], xy[1])) return bad("point ${xy[0]},${xy[1]} outside screenshot")
                return Command("tap", "tap ${xy[0]} ${xy[1]}", index, x = xy[0], y = xy[1], source = raw)
            }
            val name = rest.trim().lowercase().replace(Regex("[\\s-]+"), "_").removeSuffix("_key").removeSuffix("_button")
            val key = Verbs.KEYS[name]
                ?: return bad("unknown key '${rest.trim()}' (use back, home, recents, notifications, quicksettings, enter, delete)")
            return Command("press", "press $key", index, key = key, source = if (raw != "press $key") raw else null)
        }
        "wait" -> {
            val v = nums(tokens, 1) ?: return if (looksNumeric) bad("wait needs MS") else null
            if (v[0] !in 0..MAX_WAIT_MS) return bad("wait must be 0-$MAX_WAIT_MS ms")
            return Command("wait", raw, index, ms = v[0])
        }
        "clear" -> {
            if (tokens.isNotEmpty() && !capitalised) return bad("clear takes nothing")
            if (tokens.isNotEmpty()) return null
            return Command("clear", raw, index)
        }
        "point" -> {
            val pm = Regex("^($NUM)[\\s,]+($NUM)(.*)$", RegexOption.DOT_MATCHES_ALL).matchEntire(rest)
                ?: return if (looksNumeric) bad("point needs X Y: point X Y \"label\"") else null
            val xy = nums(listOf(pm.groupValues[1], pm.groupValues[2]), 2) ?: return bad("point needs X Y")
            if (!inBounds(xy[0], xy[1])) return bad("point ${xy[0]},${xy[1]} outside screenshot")
            val label = labelOf(pm.groupValues[3]) ?: return bad("point X Y takes an optional quoted label: point X Y \"label\"")
            return Command("point_at", raw, index, x = xy[0], y = xy[1], label = label)
        }
        "circle" -> {
            val cm = Regex("^($NUM)[\\s,]+($NUM)[\\s,]+($NUM)(.*)$", RegexOption.DOT_MATCHES_ALL).matchEntire(rest)
                ?: return if (looksNumeric) bad("circle needs X Y R") else null
            val v = nums(listOf(cm.groupValues[1], cm.groupValues[2], cm.groupValues[3]), 3) ?: return bad("circle needs X Y R")
            if (!inBounds(v[0], v[1])) return bad("circle centre outside screenshot")
            if (v[2] <= 0) return bad("circle needs a positive radius")
            val label = labelOf(cm.groupValues[4]) ?: return bad("circle takes an optional quoted label")
            return Command("circle", raw, index, x = v[0], y = v[1], r = v[2], label = label)
        }
        "arrow" -> {
            val am = Regex("^($NUM)[\\s,]+($NUM)[\\s,]+($NUM)[\\s,]+($NUM)(.*)$", RegexOption.DOT_MATCHES_ALL).matchEntire(rest)
                ?: return if (looksNumeric) bad("arrow needs X1 Y1 X2 Y2") else null
            val v = nums((1..4).map { am.groupValues[it] }, 4) ?: return bad("arrow needs X1 Y1 X2 Y2")
            if (!(inBounds(v[0], v[1]) && inBounds(v[2], v[3]))) return bad("arrow point outside screenshot")
            if (v[0] == v[2] && v[1] == v[3]) return bad("arrow needs two different points")
            val label = labelOf(am.groupValues[5]) ?: return bad("arrow takes an optional quoted label")
            return Command("arrow", raw, index, x = v[0], y = v[1], x2 = v[2], y2 = v[3], label = label)
        }
        "box" -> {
            val bm = Regex("^($NUM)[\\s,]+($NUM)[\\s,]+($NUM)[\\s,]+($NUM)(.*)$", RegexOption.DOT_MATCHES_ALL).matchEntire(rest)
                ?: return if (looksNumeric) bad("box needs X Y W H") else null
            val v = nums((1..4).map { bm.groupValues[it] }, 4) ?: return bad("box needs X Y W H")
            if (!inBounds(v[0], v[1])) return bad("box starts outside screenshot")
            if (v[2] <= 0 || v[3] <= 0) return bad("box needs positive W H")
            val label = labelOf(bm.groupValues[5]) ?: return bad("box takes an optional quoted label")
            return Command("box", raw, index, x = v[0], y = v[1], w = v[2], h = v[3], label = label)
        }
        "label" -> {
            val lm = Regex("^($NUM)[\\s,]+($NUM)(.*)$", RegexOption.DOT_MATCHES_ALL).matchEntire(rest)
                ?: return if (looksNumeric) bad("label needs X Y \"text\"") else null
            val xy = nums(listOf(lm.groupValues[1], lm.groupValues[2]), 2) ?: return bad("label needs X Y")
            if (!inBounds(xy[0], xy[1])) return bad("label outside screenshot")
            val label = labelOf(lm.groupValues[3])
            if (label.isNullOrEmpty()) return bad("label needs quoted text: label X Y \"text\"")
            return Command("label", raw, index, x = xy[0], y = xy[1], label = label)
        }
        "step" -> {
            val sm = Regex("^(\\d{1,2})[\\s,]+($NUM)[\\s,]+($NUM)(.*)$", RegexOption.DOT_MATCHES_ALL).matchEntire(rest)
                ?: return if (looksNumeric) bad("step needs K X Y") else null
            val v = nums(listOf(sm.groupValues[1], sm.groupValues[2], sm.groupValues[3]), 3) ?: return bad("step needs K X Y")
            if (!inBounds(v[1], v[2])) return bad("step outside screenshot")
            val label = labelOf(sm.groupValues[4]) ?: return bad("step takes an optional quoted label")
            return Command("step", raw, index, k = v[0], x = v[1], y = v[2], label = label)
        }
    }
    return null
}

// ------------------------------------------------------------- coordinates
/** 0-1000 grid -> [0, size - 1] pixels (same rule as Gemini computer use). */
fun gridToPx(value: Int, size: Int): Int {
    val v = value.coerceIn(0, GRID - 1)
    return (v.toDouble() / GRID * size).toInt().coerceIn(0, size - 1)
}

/** A width or height on the grid -> pixels, at least 1. */
fun gridLenToPx(value: Int, size: Int): Int = maxOf(1, (value.coerceIn(0, GRID).toDouble() / GRID * size).roundToInt())

/** Canonical line for a command after a coordinate change. */
fun formatCommand(c: Command): String {
    fun lab() = if (c.label.isNotEmpty()) " ${quote(c.label)}" else ""
    return when (c.verb) {
        "tap" -> "tap ${c.x} ${c.y}" + if (c.count > 1) " x${c.count}" else ""
        "long" -> "long ${c.x} ${c.y}" + if (c.ms != 700) " ${c.ms}" else ""
        "swipe", "drag" -> "${c.verb} ${c.x} ${c.y} ${c.x2} ${c.y2}"
        "scroll" -> "scroll ${c.x} ${c.y} ${c.dx} ${c.dy}"
        "inspect" -> "inspect ${c.x} ${c.y} ${c.w} ${c.h}"
        "box" -> "box ${c.x} ${c.y} ${c.w} ${c.h}" + lab()
        "point_at" -> "point ${c.x} ${c.y}" + lab()
        "circle" -> "circle ${c.x} ${c.y} ${c.r}" + lab()
        "arrow" -> "arrow ${c.x} ${c.y} ${c.x2} ${c.y2}" + lab()
        "label" -> "label ${c.x} ${c.y}" + lab()
        "step" -> "step ${c.k} ${c.x} ${c.y}" + lab()
        else -> c.raw
    }
}

/** Convert a command written on the 0-1000 grid to frame pixels. Scroll amounts stay as written. */
fun gridToFrame(c: Command, width: Int, height: Int): Command {
    if (c.verb !in Verbs.COORD) return c
    var out = c.copy(
        x = gridToPx(c.x, width), y = gridToPx(c.y, height),
        x2 = gridToPx(c.x2, width), y2 = gridToPx(c.y2, height),
        source = c.raw,
    )
    if (c.verb == "box" || c.verb == "inspect") out = out.copy(w = gridLenToPx(c.w, width), h = gridLenToPx(c.h, height))
    if (c.verb == "circle") out = out.copy(r = gridLenToPx(c.r, (width + height) / 2))
    return out.copy(raw = formatCommand(out))
}

/** The coordinate space a model writes in: Gemini models use a 0-1000 grid whatever the prompt says. */
fun modelSpace(model: String): String = if ("gemini" in model.lowercase()) NORM1000 else PIXELS

/**
 * Feed streamed text; get complete, validated commands back immediately.
 * `width`/`height` are the frame's pixel size.
 */
class LineParser(
    val width: Int,
    val height: Int,
    val space: String = PIXELS,
    val elements: ElementTable? = null,
) {
    var buffer = StringBuilder()
    var count = 0
    private var inFence = false
    val prose = ArrayList<String>()

    fun feed(chunk: String): List<Parsed> {
        buffer.append(chunk)
        val out = ArrayList<Parsed>()
        while (true) {
            val i = buffer.indexOf("\n")
            if (i < 0) break
            val line = buffer.substring(0, i)
            buffer.delete(0, i + 1)
            out.addAll(line(line))
        }
        return out
    }

    fun flush(): List<Parsed> {
        val line = buffer.toString()
        buffer = StringBuilder()
        return if (line.isNotBlank()) line(line) else emptyList()
    }

    private fun line(line0: String): List<Parsed> {
        var line = line0
        val stripped = line.trim()
        if (stripped.startsWith("```")) {
            inFence = !inFence
            val rest = stripped.trimStart('`').trim()
            // ```text -> a language tag; ```tap 1 2``` -> a command
            if (rest.isEmpty() || (Regex("[A-Za-z0-9_-]+").matches(rest) && rest.lowercase() !in Verbs.ALL)) return emptyList()
            line = rest
        }
        val p = if (space == NORM1000) {
            when (val q = parseLine(line, GRID + 1, GRID + 1, count, elements)) {
                is Command -> gridToFrame(q, width, height)
                else -> q
            }
        } else {
            parseLine(line, width, height, count, elements)
        }
        if (p == null) {
            if (stripped.isNotEmpty()) prose.add(stripped)
            return emptyList()
        }
        count++
        return listOf(p)
    }
}

fun parseAll(text: String, width: Int, height: Int, space: String = PIXELS, elements: ElementTable? = null): List<Parsed> {
    val p = LineParser(width, height, space, elements)
    return p.feed(text) + p.flush()
}

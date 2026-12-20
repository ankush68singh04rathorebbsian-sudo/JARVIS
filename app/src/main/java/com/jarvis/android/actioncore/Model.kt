package com.jarvis.android.actioncore

import kotlin.math.roundToInt

/** Double-quoted, with the escapes the parser reads back (\" \\ \n \t). */
fun quote(text: String): String {
    val s = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t")
    return "\"" + s + "\""
}

/** One whitespace-joined line, no control characters: app text shown to the model. */
fun oneLine(text: String, max: Int = 80): String {
    val s = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        .filter { !it.isISOControl() }
    return if (s.length > max) s.take(max - 1) + "…" else s
}

/**
 * One accessibility element as shown to the model (`#N`). Coordinates are
 * frame (screenshot) pixels. App text in here is untrusted: it is only ever
 * shown quoted, and never read from password fields.
 */
data class Element(
    val id: Int,
    val role: String,
    /** Its own names: text, description, hint, view id. Never a password's text. */
    val names: List<String>,
    /** Text of the children of an unnamed clickable row ("Inbox 3 new"). */
    val inner: String = "",
    val value: String = "",
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val enabled: Boolean = true,
    val editable: Boolean = false,
    val password: Boolean = false,
    val scrollable: Boolean = false,
    /** Title and text of the dialog it sits in, or "". */
    val dialog: String = "",
) {
    val cx: Int get() = x + w / 2
    val cy: Int get() = y + h / 2

    fun name(): String = names.firstOrNull { it.isNotBlank() }?.trim() ?: inner.trim()

    /** Every name it goes by, for the safety gate's name floor. */
    fun allNames(): List<String> {
        val out = names.map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        if (out.isEmpty() && inner.isNotBlank()) out.add(inner.trim())
        return out
    }

    /** `button "Send"`, or just the role. */
    fun describe(): String {
        val n = name()
        return if (n.isNotEmpty()) "$role ${quote(oneLine(n))}" else role
    }

    fun contains(px: Int, py: Int): Boolean = px >= x && py >= y && px < x + w && py < y + h
}

class ElementTable(val elements: LinkedHashMap<Int, Element>, val truncated: Boolean = false) {
    operator fun get(n: Int): Element? = elements[n]
    val size: Int get() = elements.size
    fun isEmpty(): Boolean = elements.isEmpty()

    /** `#2 button "Search" @734,144` (the centre, in the space the model writes). */
    fun lines(space: String, width: Int, height: Int): List<String> = elements.values.map { el ->
        var cx = el.cx
        var cy = el.cy
        if (space == NORM1000) {
            cx = (cx * 1000.0 / maxOf(1, width)).roundToInt()
            cy = (cy * 1000.0 / maxOf(1, height)).roundToInt()
        }
        val sb = StringBuilder("#${el.id} ${el.role}")
        val name = el.name()
        if (name.isNotEmpty()) sb.append(" ").append(quote(oneLine(name)))
        if (el.value.isNotEmpty() && el.value != name) sb.append(" = ").append(quote(oneLine(el.value)))
        if (el.password) sb.append(" (password)")
        if (!el.enabled) sb.append(" (disabled)")
        sb.append(" @$cx,$cy")
        sb.toString()
    }

    /** The smallest element under a point (what a tap there lands on), or null. */
    fun hit(px: Int, py: Int): Element? = elements.values
        .filter { it.contains(px, py) && !it.scrollable }
        .minByOrNull { it.w.toLong() * it.h }
}

/** One screenshot, downscaled, with what the accessibility tree said about it. */
class Frame(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    val screenWidth: Int,
    val screenHeight: Int,
    val table: ElementTable? = null,
    /** The app in front (its label), or null. */
    val app: String? = null,
    /** The text field with input focus, as a table element, or null. */
    val focused: Element? = null,
    val keyboard: Boolean = false,
    /** A 16x32 luminance thumbnail, to tell whether the screen changed. */
    val thumb: IntArray = IntArray(0),
    val seq: Int = 0,
) {
    /** Frame pixels per screen pixel. */
    val scale: Double get() = width.toDouble() / maxOf(1, screenWidth)

    fun changedFrom(other: Frame?): Boolean {
        if (other == null || other.thumb.size != thumb.size || thumb.isEmpty()) return true
        var diff = 0L
        for (i in thumb.indices) diff += kotlin.math.abs(thumb[i] - other.thumb[i])
        return diff.toDouble() / thumb.size > 3.0
    }
}

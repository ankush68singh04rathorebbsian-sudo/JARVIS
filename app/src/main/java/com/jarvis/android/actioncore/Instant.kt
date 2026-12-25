package com.jarvis.android.actioncore

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/*
 * Instant commands: a small English grammar matched before any model call
 * (Android port of Freefall's instant.py).
 *
 *   open <app>                    -> open "<app>"
 *   scroll up|down [N|a bit|a lot] -> scroll X Y 0 DY
 *   page down | scroll down a page | half a page
 *   go back | back                -> press back
 *   go home | home                -> press home
 *   recent apps | recents         -> press recents
 *   open notifications | quick settings
 *   press <key>                   -> press <key>
 *   type <text>                   -> type "<text>"
 *   again | a little more         -> the last scroll again (within 15 s), or half of it
 *
 * A match becomes ordinary command lines that go through the same safety gate
 * and mode (dry run, act, guide) as lines a model wrote. Anything else
 * ("open settings and turn on dark mode", "type a reply to Anna") goes to the model.
 */
object Instant {
    const val REPEAT_WINDOW_MS = 15_000L
    const val NOTCH_PX = 120
    private const val PAGE_FRACTION = 0.7

    private val IC = RegexOption.IGNORE_CASE
    private val TASKY = Regex("\\b(and|then|in|into|on|onto|to|with|for|from|at|about|after|before|until|so|that|which|if)\\b|[,;:!?]", IC)
    private val ARTICLE = Regex("^(a|an|the|my|some|this|that|new)\\b", IC)
    private val OPEN_NAME = Regex("^[\\p{L}\\p{N} .'&+~/-]+$")
    private val POLITE = Regex("^(?:please\\s+|hey\\s+action[,\\s]+|action[,\\s]+|can you\\s+|could you\\s+)+", IC)
    private val SCROLL = Regex(
        "^(?:scroll|swipe)\\s+(up|down)(?:\\s+(?:by\\s+)?(\\d{1,2})(?:\\s+(?:times|notches|steps|lines))?|\\s+(a\\s+(?:little\\s+)?bit|a\\s+little|a\\s+lot|more))?$",
        IC,
    )
    private val PAGE_SCROLL = Regex(
        "^(?:scroll|go|move)\\s+(up|down)\\s+(?:by\\s+)?(?:(half)\\s+(?:a\\s+|of\\s+a\\s+)?|(a|one|two|three|four|five|\\d)\\s+(?:full\\s+|whole\\s+)?)(?:page|screen)s?$",
        IC,
    )
    private val PAGE_KEY = Regex("^page\\s+(up|down)$", IC)
    private val REPEAT = Regex(
        "^(?:(again|once\\s+more|one\\s+more\\s+time|keep\\s+going|keep\\s+scrolling|scroll\\s+more|more)|((?:a\\s+)?(?:little|tiny|bit)(?:\\s+bit)?\\s+more))$",
        IC,
    )
    private val WORDS = mapOf("a" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5)
    private val KEY_PHRASES = mapOf(
        "back" to "back", "go back" to "back", "press back" to "back",
        "home" to "home", "go home" to "home", "go to home" to "home", "home screen" to "home", "go to the home screen" to "home",
        "recents" to "recents", "recent apps" to "recents", "show recent apps" to "recents", "app switcher" to "recents",
        "notifications" to "notifications", "show notifications" to "notifications", "open notifications" to "notifications",
        "open the notifications" to "notifications", "pull down notifications" to "notifications",
        "quick settings" to "quicksettings", "open quick settings" to "quicksettings", "show quick settings" to "quicksettings",
    )

    private fun clean(text: String): String {
        var s = text.trim().replace('’', '\'')
        s = POLITE.replace(s, "")
        s = Regex(",?\\s+please[.!]*$", IC).replace(s, "")
        return s.trimEnd(' ', '.', '!').trim()
    }

    private fun quotedBody(s0: String): String? {
        val s = s0.trim()
        if (s.length >= 2 && s[0] == s[s.length - 1] && (s[0] == '"' || s[0] == '\'')) return s.substring(1, s.length - 1)
        if (s.length >= 2 && s[0] == '“' && s[s.length - 1] == '”') return s.substring(1, s.length - 1)
        return null
    }

    /**
     * Command lines for `text`, or null (send it to the model). `lastScroll`
     * is (time ms, dx, dy) of the last scroll that ran; "again" only matches
     * within 15 s of it. `width`/`height`: the frame size.
     */
    fun match(text: String, width: Int, height: Int, lastScroll: Triple<Long, Int, Int>? = null, now: Long = 0): List<String>? {
        if (text.trim().contains('\n') || text.length > MAX_TYPE_CHARS + 16 || width <= 0 || height <= 0) return null
        val s = clean(text)
        if (s.isEmpty()) return null
        val low = s.lowercase()
        val cx = width / 2
        val cy = height / 2
        val verb = low.substringBefore(' ')
        val rest = if (' ' in s) s.substringAfter(' ').trim() else ""

        KEY_PHRASES[low]?.let { return listOf("press $it") }

        if (verb == "type" && rest.isNotEmpty()) {
            val q = quotedBody(rest)
            val body = q ?: rest.also { if (ARTICLE.containsMatchIn(it) || TASKY.containsMatchIn(it)) return null }
            if (body.isEmpty() || body.length > MAX_TYPE_CHARS || body.any { it.isISOControl() }) return null
            return listOf("type ${quote(body)}")
        }
        if (verb == "open" && rest.isNotEmpty()) {
            var name = Regex("^(the|my)\\s+", IC).replace(rest, "").trim()
            name = Regex("\\s+(app|application)$", IC).replace(name, "").trim()
            if (name.isEmpty() || name.length > 60 || name.split(Regex("\\s+")).size > 4 || !OPEN_NAME.matches(name) ||
                ARTICLE.containsMatchIn(name) || TASKY.containsMatchIn(name) ||
                name.lowercase() in setOf("it", "this", "that", "up", "a new tab", "new tab", "tab", "menu")
            ) return null
            return listOf("open ${quote(name)}")
        }
        if (verb == "press" && rest.isNotEmpty()) {
            val k = rest.lowercase().removePrefix("the ").removeSuffix(" key").removeSuffix(" button").trim().replace(' ', '_')
            val key = Verbs.KEYS[k] ?: return null
            return listOf("press $key")
        }
        SCROLL.matchEntire(low)?.let { m ->
            val sign = if (m.groupValues[1] == "down") 1 else -1
            var notches = 3
            if (m.groupValues[2].isNotEmpty()) {
                notches = m.groupValues[2].toInt()
                if (notches !in 1..30) return null
            } else if (m.groupValues[3].isNotEmpty()) {
                val word = m.groupValues[3]
                notches = if ("lot" in word) 8 else if (word == "more") 3 else 1
            }
            return listOf("scroll $cx $cy 0 ${sign * notches * NOTCH_PX}")
        }
        PAGE_SCROLL.matchEntire(low)?.let { m ->
            val sign = if (m.groupValues[1] == "down") 1 else -1
            val pages = if (m.groupValues[2].isNotEmpty()) 0.5 else (WORDS[m.groupValues[3]] ?: m.groupValues[3].toInt()).toDouble()
            if (pages <= 0 || pages > 10) return null
            return listOf("scroll $cx $cy 0 ${(sign * maxOf(NOTCH_PX.toDouble(), pages * height * PAGE_FRACTION)).roundToInt()}")
        }
        PAGE_KEY.matchEntire(low)?.let { m ->
            val sign = if (m.groupValues[1] == "down") 1 else -1
            return listOf("scroll $cx $cy 0 ${(sign * height * PAGE_FRACTION).roundToInt()}")
        }
        REPEAT.matchEntire(low)?.let { m ->
            val last = lastScroll ?: return null
            val (t, dx, dy) = last
            if (now - t !in 0..REPEAT_WINDOW_MS || (dx == 0 && dy == 0)) return null
            val k = if (m.groupValues[2].isNotEmpty()) 0.5 else 1.0
            return listOf("scroll $cx $cy ${scaled(dx, k)} ${scaled(dy, k)}")
        }
        return null
    }

    private fun scaled(v: Int, k: Double): Int = if (v == 0) 0 else (sign(v.toDouble()) * maxOf(40.0, abs(v) * k)).roundToInt()
}

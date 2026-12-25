package com.jarvis.android.actioncore

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.roundToInt

/**
 * Reads the accessibility tree of the windows the user sees into the element
 * table the model gets as `#N` lines. Password fields are listed by their
 * label only: their text is never read.
 */
class ScreenReader(private val svc: AccessibilityService) {
    class Result(
        val table: ElementTable,
        val nodes: Map<Int, AccessibilityNodeInfo>,
        val focused: Element?,
        val focusedNode: AccessibilityNodeInfo?,
        val app: String?,
        val keyboard: Boolean,
    )

    companion object {
        const val MAX_ELEMENTS = 120
        private const val MAX_NODES = 2500
    }

    private var visited = 0

    fun read(screenW: Int, screenH: Int, scale: Double): Result {
        val elements = LinkedHashMap<Int, Element>()
        val nodes = HashMap<Int, AccessibilityNodeInfo>()
        val screen = Rect(0, 0, screenW, screenH)
        val area = screenW.toLong() * screenH
        var truncated = false
        visited = 0
        val own = svc.packageName

        val windows: List<AccessibilityWindowInfo> = try {
            svc.windows ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val keyboard = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        val chosen = windows.filter { w ->
            val b = Rect().also { w.getBoundsInScreen(it) }
            when (w.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> true
                // The notification shade and system dialogs; not the thin status and nav bars.
                AccessibilityWindowInfo.TYPE_SYSTEM -> b.width().toLong() * b.height() > area / 4
                else -> false
            }
        }.sortedByDescending { it.layer }

        val roots = ArrayList<Pair<AccessibilityNodeInfo, String>>()
        for (w in chosen) {
            val root = try { w.root } catch (e: Exception) { null } ?: continue
            if (root.packageName?.toString() == own) continue
            val b = Rect().also { w.getBoundsInScreen(it) }
            val isDialog = w.type == AccessibilityWindowInfo.TYPE_APPLICATION && b.width().toLong() * b.height() < area * 85 / 100
            val dialog = if (isDialog) oneLine(listOfNotNull(w.title?.toString(), innerText(root, 6, 200)).joinToString(" "), 240) else ""
            roots.add(root to dialog)
        }
        if (roots.isEmpty()) svc.rootInActiveWindow?.let { if (it.packageName?.toString() != own) roots.add(it to "") }

        val appPkg = windows.firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?.let { try { it.root?.packageName?.toString() } catch (e: Exception) { null } }
            ?: roots.firstOrNull()?.first?.packageName?.toString()

        fun walk(node: AccessibilityNodeInfo, dialog: String, depth: Int) {
            if (visited++ > MAX_NODES || depth > 60) return
            if (elements.size >= MAX_ELEMENTS) {
                truncated = true
                return
            }
            val r = Rect()
            node.getBoundsInScreen(r)
            if (node.isVisibleToUser && r.intersect(screen) && r.width() > 1 && r.height() > 1) {
                val bigScroll = node.isScrollable && r.width().toLong() * r.height() > area / 20
                val interactive = node.isClickable || node.isLongClickable || node.isCheckable || node.isEditable || bigScroll
                if (interactive) {
                    val id = elements.size + 1
                    elements[id] = element(id, node, r, scale, dialog)
                    nodes[id] = node
                }
            }
            for (i in 0 until node.childCount) {
                val c = try { node.getChild(i) } catch (e: Exception) { null } ?: continue
                walk(c, dialog, depth + 1)
            }
        }
        for ((root, dialog) in roots) walk(root, dialog, 0)

        // The text field with input focus (typing goes there).
        val fNode = try { svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (e: Exception) { null }
            ?.takeIf { it.isEditable && it.packageName?.toString() != own }
        var focused: Element? = null
        if (fNode != null) {
            val fr = Rect().also { fNode.getBoundsInScreen(it) }
            focused = elements.values.firstOrNull { e -> nodes[e.id]?.let { same(it, fNode) } == true }
                ?: element(0, fNode, fr, scale, "")
        }
        val app = appPkg?.let { label(it) }
        return Result(ElementTable(elements, truncated), nodes, focused, fNode, app, keyboard)
    }

    private fun same(a: AccessibilityNodeInfo, b: AccessibilityNodeInfo): Boolean {
        val ra = Rect().also { a.getBoundsInScreen(it) }
        val rb = Rect().also { b.getBoundsInScreen(it) }
        return ra == rb && a.className == b.className
    }

    fun label(pkg: String): String = try {
        val pm = svc.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    private fun role(n: AccessibilityNodeInfo): String {
        val c = n.className?.toString() ?: ""
        return when {
            n.isEditable || c.endsWith("EditText") || c.endsWith("AutoCompleteTextView") -> "textfield"
            c.endsWith("Switch") || c.endsWith("SwitchCompat") || c.endsWith("SwitchMaterial") -> "switch"
            c.endsWith("CheckBox") -> "checkbox"
            c.endsWith("RadioButton") -> "radio"
            c.endsWith("ToggleButton") -> "toggle"
            c.endsWith("SeekBar") || c.endsWith("Slider") || c.endsWith("RatingBar") -> "slider"
            c.endsWith("Spinner") -> "dropdown"
            c.endsWith("Button") -> "button"
            c.endsWith("ImageView") -> "image"
            n.isCheckable -> "checkbox"
            n.isScrollable && !n.isClickable -> "list"
            c.endsWith("TextView") -> "link"
            c.endsWith("TabWidget") -> "tabs"
            n.isClickable || n.isLongClickable -> "button"
            else -> "element"
        }
    }

    /** Text of the children: what an unnamed clickable row shows ("Mom  Hi there"). */
    private fun innerText(n: AccessibilityNodeInfo, depth: Int, max: Int): String {
        val sb = StringBuilder()
        fun go(x: AccessibilityNodeInfo, d: Int) {
            if (sb.length >= max || d > depth) return
            for (i in 0 until x.childCount) {
                val c = try { x.getChild(i) } catch (e: Exception) { null } ?: continue
                if (!c.isVisibleToUser) continue
                val t = if (c.isPassword) null else c.text?.toString()
                val s = t?.takeIf { it.isNotBlank() } ?: c.contentDescription?.toString()
                if (!s.isNullOrBlank()) sb.append(s.trim()).append("  ")
                go(c, d + 1)
                if (sb.length >= max) return
            }
        }
        go(n, 0)
        return sb.toString().trim().take(max)
    }

    private fun element(id: Int, n: AccessibilityNodeInfo, r: Rect, scale: Double, dialog: String): Element {
        val pwd = n.isPassword
        val showingHint = n.isShowingHintText
        val text = if (pwd || showingHint) null else n.text?.toString()
        val desc = n.contentDescription?.toString()
        val hint = n.hintText?.toString() ?: if (showingHint) n.text?.toString() else null
        val labeledBy = try { n.labeledBy?.text?.toString() } catch (e: Exception) { null }
        val resId = n.viewIdResourceName?.substringAfter(":id/")?.replace('_', ' ')
        val names: List<String>
        var value = ""
        if (n.isEditable) {
            names = listOfNotNull(labeledBy, hint, desc).filter { it.isNotBlank() }.ifEmpty { listOfNotNull(resId) }
            value = text ?: ""
        } else {
            names = listOfNotNull(text, desc, hint).filter { it.isNotBlank() }
        }
        val inner = if (names.isEmpty() && !n.isEditable) innerText(n, 4, 100) else ""
        val finalNames = if (names.isEmpty() && inner.isEmpty() && resId != null) listOf(resId) else names
        if (n.isCheckable) value = if (n.isChecked) "on" else "off"
        n.stateDescription?.toString()?.takeIf { it.isNotBlank() }?.let { value = it }
        return Element(
            id = id,
            role = role(n),
            names = finalNames.map { oneLine(it, 120) },
            inner = oneLine(inner, 100),
            value = if (pwd) "" else oneLine(value, 80),
            x = (r.left * scale).roundToInt(),
            y = (r.top * scale).roundToInt(),
            w = maxOf(1, (r.width() * scale).roundToInt()),
            h = maxOf(1, (r.height() * scale).roundToInt()),
            enabled = n.isEnabled,
            editable = n.isEditable,
            password = pwd,
            scrollable = n.isScrollable,
            dialog = dialog,
        )
    }
}

package com.jarvis.android

import android.content.Context
import android.net.Uri
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

internal data class XlsxEditResult(
    val ok: Boolean,
    val message: String,
    val cellRef: String = "",
    val previousValue: String = "",
    val newValue: String = ""
)

/**
 * Zero-dependency pure-Kotlin `.xlsx` reader & background cell editor.
 * Uses only standard JDK ZIP + XML DOM APIs (no Apache POI bloat — safe on 4 GB RAM phones).
 * Supports cell coordinates like `E4` or `(row=4, col=5)`, shared strings, inline strings,
 * numeric cells, and in-place substring replacement without opening Excel.
 */
internal object JarvisXlsxEngine {

    fun columnIndexToLetters(colOneBased: Int): String {
        require(colOneBased >= 1) { "Column must be >= 1" }
        var n = colOneBased
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    fun lettersToColumnIndex(letters: String): Int {
        val clean = letters.trim().uppercase(Locale.ROOT)
        require(clean.isNotEmpty() && clean.all { it in 'A'..'Z' }) { "Invalid column letters: $letters" }
        var col = 0
        for (ch in clean) {
            col = col * 26 + (ch - 'A' + 1)
        }
        return col
    }

    fun cellRef(rowOneBased: Int, colOneBased: Int): String {
        require(rowOneBased >= 1) { "Row must be >= 1" }
        return "${columnIndexToLetters(colOneBased)}$rowOneBased"
    }

    fun parseCellRef(ref: String): Pair<Int, Int>? {
        val match = Regex("^([A-Za-z]+)([0-9]+)$").matchEntire(ref.trim()) ?: return null
        val col = lettersToColumnIndex(match.groupValues[1])
        val row = match.groupValues[2].toIntOrNull() ?: return null
        return if (row >= 1 && col >= 1) row to col else null
    }

    fun readCellFromUri(context: Context, uri: Uri, targetCell: String, sheetIndex: Int = 1): XlsxEditResult =
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use(InputStream::readBytes)
                ?: return XlsxEditResult(false, "Could not open spreadsheet. Re-link the file in the LINKS tab.")
            readCell(bytes, targetCell, sheetIndex)
        }.getOrElse { XlsxEditResult(false, "Failed to read spreadsheet: ${it.message}") }

    fun replaceInCellUri(
        context: Context,
        uri: Uri,
        targetCell: String,
        find: String,
        replacement: String,
        sheetIndex: Int = 1
    ): XlsxEditResult = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use(InputStream::readBytes)
            ?: return XlsxEditResult(false, "Could not open spreadsheet. Re-link the file in the LINKS tab.")
        val (updatedBytes, result) = replaceInCellBytes(bytes, targetCell, find, replacement, sheetIndex)
        if (!result.ok || updatedBytes == null) return result
        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
            out.write(updatedBytes)
            out.flush()
        } ?: return XlsxEditResult(false, "Could not write back to spreadsheet (read-only permission).")
        result
    }.getOrElse { XlsxEditResult(false, "Failed to update spreadsheet: ${it.message}") }

    fun setCellUri(
        context: Context,
        uri: Uri,
        targetCell: String,
        newValue: String,
        sheetIndex: Int = 1
    ): XlsxEditResult = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use(InputStream::readBytes)
            ?: return XlsxEditResult(false, "Could not open spreadsheet. Re-link the file in the LINKS tab.")
        val (updatedBytes, result) = setCellBytes(bytes, targetCell, newValue, sheetIndex)
        if (!result.ok || updatedBytes == null) return result
        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
            out.write(updatedBytes)
            out.flush()
        } ?: return XlsxEditResult(false, "Could not write back to spreadsheet (read-only permission).")
        result
    }.getOrElse { XlsxEditResult(false, "Failed to save spreadsheet: ${it.message}") }

    fun readCell(xlsxBytes: ByteArray, targetCell: String, sheetIndex: Int = 1): XlsxEditResult {
        val parsedRef = parseCellRef(targetCell) ?: return XlsxEditResult(false, "Invalid cell reference: $targetCell")
        val normalizedRef = cellRef(parsedRef.first, parsedRef.second)
        val entries = unzipAll(xlsxBytes)
        val sheetPath = "xl/worksheets/sheet$sheetIndex.xml"
        val sheetBytes = entries[sheetPath] ?: return XlsxEditResult(false, "Sheet $sheetIndex not found in workbook.")
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
        val doc = parseXml(sheetBytes)
        val cell = findCellElement(doc, normalizedRef)
            ?: return XlsxEditResult(true, "Cell $normalizedRef is currently empty.", normalizedRef, "", "")
        val value = readCellValue(cell, sharedStrings)
        return XlsxEditResult(true, "Cell $normalizedRef = “$value”", normalizedRef, value, value)
    }

    fun replaceInCellBytes(
        xlsxBytes: ByteArray,
        targetCell: String,
        find: String,
        replacement: String,
        sheetIndex: Int = 1
    ): Pair<ByteArray?, XlsxEditResult> {
        val parsedRef = parseCellRef(targetCell) ?: return null to XlsxEditResult(false, "Invalid cell reference: $targetCell")
        val normalizedRef = cellRef(parsedRef.first, parsedRef.second)
        val entries = unzipAll(xlsxBytes).toMutableMap()
        val sheetPath = "xl/worksheets/sheet$sheetIndex.xml"
        val sheetBytes = entries[sheetPath] ?: return null to XlsxEditResult(false, "Sheet $sheetIndex not found in workbook.")
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
        val doc = parseXml(sheetBytes)
        val cell = findCellElement(doc, normalizedRef)
            ?: return null to XlsxEditResult(false, "Cell $normalizedRef is empty — nothing matching “$find” found.", normalizedRef)
        val before = readCellValue(cell, sharedStrings)
        if (!before.contains(find)) {
            return null to XlsxEditResult(
                false,
                "Cell $normalizedRef contains “$before”, which does not include “$find”.",
                normalizedRef,
                before,
                before
            )
        }
        val after = before.replace(find, replacement)
        writeCellValue(doc, cell, after)
        entries[sheetPath] = serializeXml(doc)
        return rezip(entries) to XlsxEditResult(
            ok = true,
            message = "Updated $normalizedRef: “$before” → “$after”.",
            cellRef = normalizedRef,
            previousValue = before,
            newValue = after
        )
    }

    fun setCellBytes(
        xlsxBytes: ByteArray,
        targetCell: String,
        newValue: String,
        sheetIndex: Int = 1
    ): Pair<ByteArray?, XlsxEditResult> {
        val parsedRef = parseCellRef(targetCell) ?: return null to XlsxEditResult(false, "Invalid cell reference: $targetCell")
        val (rowNum, _) = parsedRef
        val normalizedRef = cellRef(parsedRef.first, parsedRef.second)
        val entries = unzipAll(xlsxBytes).toMutableMap()
        val sheetPath = "xl/worksheets/sheet$sheetIndex.xml"
        val sheetBytes = entries[sheetPath] ?: return null to XlsxEditResult(false, "Sheet $sheetIndex not found in workbook.")
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
        val doc = parseXml(sheetBytes)
        val cell = getOrCreateCellElement(doc, rowNum, normalizedRef)
        val before = readCellValue(cell, sharedStrings)
        writeCellValue(doc, cell, newValue)
        entries[sheetPath] = serializeXml(doc)
        return rezip(entries) to XlsxEditResult(
            ok = true,
            message = "Set $normalizedRef: “$before” → “$newValue”.",
            cellRef = normalizedRef,
            previousValue = before,
            newValue = newValue
        )
    }

    private fun readCellValue(cell: Element, sharedStrings: List<String>): String {
        val type = cell.getAttribute("t")
        return when (type) {
            "s" -> {
                val idx = firstChildText(cell, "v")?.trim()?.toIntOrNull()
                if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
            }
            "inlineStr" -> {
                val isNodes = cell.getElementsByTagName("is")
                if (isNodes.length > 0) {
                    val tNodes = (isNodes.item(0) as Element).getElementsByTagName("t")
                    (0 until tNodes.length).joinToString("") { tNodes.item(it).textContent.orEmpty() }
                } else ""
            }
            else -> firstChildText(cell, "v").orEmpty()
        }
    }

    private fun writeCellValue(doc: Document, cell: Element, newValue: String) {
        while (cell.hasChildNodes()) cell.removeChild(cell.firstChild)
        val asNumber = newValue.trim().toDoubleOrNull()
        val looksNumeric = asNumber != null &&
            newValue.trim().matches(Regex("^-?\\d+(\\.\\d+)?$"))
        if (looksNumeric) {
            cell.removeAttribute("t")
            val v = doc.createElement("v")
            v.textContent = newValue.trim()
            cell.appendChild(v)
        } else {
            cell.setAttribute("t", "inlineStr")
            val isEl = doc.createElement("is")
            val tEl = doc.createElement("t")
            tEl.setAttribute("xml:space", "preserve")
            tEl.textContent = newValue
            isEl.appendChild(tEl)
            cell.appendChild(isEl)
        }
    }

    private fun findCellElement(doc: Document, ref: String): Element? {
        val cells = doc.getElementsByTagName("c")
        for (i in 0 until cells.length) {
            val el = cells.item(i) as? Element ?: continue
            if (el.getAttribute("r").equals(ref, ignoreCase = true)) return el
        }
        return null
    }

    private fun getOrCreateCellElement(doc: Document, rowNum: Int, ref: String): Element {
        findCellElement(doc, ref)?.let { return it }
        val sheetData = doc.getElementsByTagName("sheetData").item(0) as? Element
            ?: doc.documentElement
        var rowEl: Element? = null
        val rows = sheetData.getElementsByTagName("row")
        for (i in 0 until rows.length) {
            val r = rows.item(i) as? Element ?: continue
            if (r.getAttribute("r").toIntOrNull() == rowNum) {
                rowEl = r
                break
            }
        }
        if (rowEl == null) {
            rowEl = doc.createElement("row").apply { setAttribute("r", rowNum.toString()) }
            sheetData.appendChild(rowEl)
        }
        return doc.createElement("c").apply { setAttribute("r", ref) }.also { rowEl.appendChild(it) }
    }

    private fun firstChildText(parent: Element, tagName: String): String? {
        val list = parent.getElementsByTagName(tagName)
        return if (list.length > 0) list.item(0).textContent else null
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> = runCatching {
        val doc = parseXml(bytes)
        val items = doc.getElementsByTagName("si")
        (0 until items.length).map { i ->
            val si = items.item(i) as Element
            val tNodes = si.getElementsByTagName("t")
            (0 until tNodes.length).joinToString("") { tNodes.item(it).textContent.orEmpty() }
        }
    }.getOrDefault(emptyList())

    private fun unzipAll(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    map[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return map
    }

    private fun rezip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            entries.forEach { (name, data) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            // Harden against XXE
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val builder = factory.newDocumentBuilder()
        val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        return builder.parse(InputSource(StringReader(text)))
    }

    private fun serializeXml(doc: Document): ByteArray {
        val transformer = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
            setOutputProperty(OutputKeys.INDENT, "no")
        }
        val out = ByteArrayOutputStream()
        transformer.transform(DOMSource(doc), StreamResult(out))
        return out.toByteArray()
    }
}

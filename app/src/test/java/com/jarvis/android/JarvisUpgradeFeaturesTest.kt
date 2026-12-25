package com.jarvis.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class JarvisUpgradeFeaturesTest {

    private fun buildTestXlsx(): ByteArray {
        val sharedStrings = """<?xml version="1.0" encoding="UTF-8"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="1" uniqueCount="1">
                <si><t>Batch 26 total</t></si>
            </sst>""".trimIndent()
        val sheet1 = """<?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                <sheetData>
                    <row r="4">
                        <c r="E4" t="s"><v>0</v></c>
                        <c r="F4"><v>26</v></c>
                    </row>
                </sheetData>
            </worksheet>""".trimIndent()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zos.write(sharedStrings.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zos.write(sheet1.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    @Test fun convertsRowColAndA1References() {
        assertEquals("E4", JarvisXlsxEngine.cellRef(4, 5))
        assertEquals(4 to 5, JarvisXlsxEngine.parseCellRef("e4"))
        assertEquals("AA1", JarvisXlsxEngine.cellRef(1, 27))
        assertEquals(1 to 27, JarvisXlsxEngine.parseCellRef("AA1"))
    }

    @Test fun readsAndReplacesSharedStringAndNumericCellsInXlsx() {
        val original = buildTestXlsx()
        val readE4 = JarvisXlsxEngine.readCell(original, "E4")
        assertTrue(readE4.ok)
        assertEquals("Batch 26 total", readE4.newValue)

        val (updated1, res1) = JarvisXlsxEngine.replaceInCellBytes(original, "E4", "26", "13")
        assertTrue(res1.ok)
        assertNotNull(updated1)
        assertEquals("Batch 13 total", JarvisXlsxEngine.readCell(updated1!!, "E4").newValue)

        val (updated2, res2) = JarvisXlsxEngine.replaceInCellBytes(updated1, "F4", "26", "13")
        assertTrue(res2.ok)
        assertNotNull(updated2)
        assertEquals("13", JarvisXlsxEngine.readCell(updated2!!, "F4").newValue)

        val (updated3, res3) = JarvisXlsxEngine.setCellBytes(updated2, "G7", "99")
        assertTrue(res3.ok)
        assertEquals("99", JarvisXlsxEngine.readCell(updated3!!, "G7").newValue)
    }

    @Test fun parsesBackgroundNotificationXlsxAndConnectorCommands() {
        val notif1 = JarvisAppCommandRouter.parseSpecialCommand("did gemini finish my task?")
        assertTrue(notif1 is ParsedSpecialCommand.NotificationCheck)
        assertEquals("gemini", (notif1 as ParsedSpecialCommand.NotificationCheck).query.lowercase())

        val notif2 = JarvisAppCommandRouter.parseSpecialCommand("check chatgpt")
        assertTrue(notif2 is ParsedSpecialCommand.NotificationCheck)
        assertEquals("chatgpt", (notif2 as ParsedSpecialCommand.NotificationCheck).query.lowercase())

        val xlsx1 = JarvisAppCommandRouter.parseSpecialCommand("in sheet abcd row 4 col 5 replace 26 with 13")
        assertTrue(xlsx1 is ParsedSpecialCommand.XlsxReplace)
        xlsx1 as ParsedSpecialCommand.XlsxReplace
        assertEquals("abcd", xlsx1.aliasHint)
        assertEquals("E4", xlsx1.cellRef)
        assertEquals("26", xlsx1.find)
        assertEquals("13", xlsx1.replacement)

        val xlsx2 = JarvisAppCommandRouter.parseSpecialCommand("set cell E4 to 13")
        assertTrue(xlsx2 is ParsedSpecialCommand.XlsxSet)
        assertEquals("E4", (xlsx2 as ParsedSpecialCommand.XlsxSet).cellRef)
        assertEquals("13", xlsx2.value)

        val conn = JarvisAppCommandRouter.parseSpecialCommand("run connector mysheet sync now")
        assertTrue(conn is ParsedSpecialCommand.RunConnector)
        assertEquals("mysheet", (conn as ParsedSpecialCommand.RunConnector).name)
        assertEquals("sync now", conn.payload)
    }

    @Test fun enforcesHttpsOnlyConnectorUrls() {
        assertTrue(JarvisConnectorStore.isSafeHttpsUrl("https://script.google.com/macros/s/abc/exec"))
        assertFalse(JarvisConnectorStore.isSafeHttpsUrl("http://insecure.example.com/hook"))
        assertFalse(JarvisConnectorStore.isSafeHttpsUrl("javascript:alert(1)"))
        assertFalse(JarvisConnectorStore.isSafeHttpsUrl("https://bad url.com"))
    }
}

package com.example

import com.example.editor.CodeEditorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeEditorUtilsTest {

    @Test
    fun `cursor line and column computes accurately`() {
        val code = "extends Node\n\nfunc _ready():\n    pass"
        assertEquals(1 to 1, CodeEditorUtils.cursorLineAndColumn(code, 0))
        assertEquals(3 to 1, CodeEditorUtils.cursorLineAndColumn(code, 14))
        assertEquals(4 to 9, CodeEditorUtils.cursorLineAndColumn(code, code.length))
    }

    @Test
    fun `auto indent adds four spaces after colon`() {
        val (result, cursor) = CodeEditorUtils.applySmartEdit("func _ready():", "func _ready():\n", 15)
        assertEquals("func _ready():\n    ", result)
        assertEquals(result.length, cursor)
    }

    @Test
    fun `auto close brackets and quotes inserts pair`() {
        val (parenText, parenCursor) = CodeEditorUtils.applySmartEdit("print", "print(", 6)
        assertEquals("print()", parenText)
        assertEquals(6, parenCursor)

        val (quoteText, quoteCursor) = CodeEditorUtils.applySmartEdit("var s = ", "var s = \"", 9)
        assertEquals("var s = \"\"", quoteText)
        assertEquals(9, quoteCursor)
    }

    @Test
    fun `bracket matcher finds pair around cursor`() {
        val pair = CodeEditorUtils.findMatchingBracket("var x = Vector2(10, 20)", 16)
        assertNotNull(pair)
        assertEquals(15, pair?.first)
        assertEquals(22, pair?.second)
    }

    @Test
    fun `find and replace supports plain and regex modes`() {
        val code = "var hp = 10\nvar max_hp = 20\nvar mp = 5"
        val (matches, err) = CodeEditorUtils.findAllMatches(code, """\d+""", useRegex = true, caseSensitive = false)
        assertNull(err)
        assertEquals(3, matches.size)

        val replaced = CodeEditorUtils.replaceAllMatches(code, "hp", "health", useRegex = false, caseSensitive = true)
        assertTrue(replaced.contains("var health = 10"))
        assertTrue(replaced.contains("var max_health = 20"))

        val (_, invalidErr) = CodeEditorUtils.findAllMatches(code, "[unclosed", useRegex = true, caseSensitive = false)
        assertNotNull(invalidErr)
    }

    @Test
    fun `detectGodotVersion and compatibility check work accurately`() {
        val cfg44 = """config/features=PackedStringArray("4.4", "GL Compatibility")"""
        val cfg43 = """config/features=PackedStringArray("4.3", "Mobile")"""
        assertEquals("4.4", CodeEditorUtils.detectGodotVersion(cfg44))
        assertEquals("4.3", CodeEditorUtils.detectGodotVersion(cfg43))
        assertTrue(CodeEditorUtils.isVersionCompatible("4.4", "4.4"))
        assertTrue(CodeEditorUtils.isVersionCompatible("4.4.1", "4.4"))
        assertFalse(CodeEditorUtils.isVersionCompatible("4.3", "4.4"))
        assertTrue(CodeEditorUtils.isVersionCompatible(null, "4.4"))
    }
}

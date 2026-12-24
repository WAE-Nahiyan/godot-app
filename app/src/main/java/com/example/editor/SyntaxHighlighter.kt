package com.example.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.example.data.SyntaxLanguage
import com.example.ui.theme.AppTokens

/**
 * High-contrast syntax highlighter for GDScript, TSCN/TRES, JSON, INI/project.godot, and GDShader.
 */
object SyntaxHighlighter {

    private val gdKeywords = setOf(
        "and", "as", "assert", "await", "break", "breakpoint", "class", "class_name",
        "const", "continue", "elif", "else", "enum", "extends", "false", "for", "func",
        "if", "in", "is", "match", "namespace", "not", "null", "or", "pass", "preload",
        "load", "return", "self", "signal", "static", "super", "trait", "true", "var",
        "void", "while", "yield",
    )

    private val gdTypes = setOf(
        "bool", "int", "float", "String", "StringName", "NodePath", "Vector2", "Vector2i",
        "Vector3", "Vector3i", "Vector4", "Rect2", "Transform2D", "Transform3D", "Basis",
        "Quaternion", "Color", "Array", "Dictionary", "PackedStringArray", "PackedInt32Array",
        "PackedFloat32Array", "PackedVector2Array", "Object", "Node", "Node2D", "Node3D",
        "Control", "CanvasLayer", "Label", "Button", "Sprite2D", "CharacterBody2D",
        "CharacterBody3D", "RigidBody2D", "Area2D", "Timer", "Camera2D", "Resource",
        "Callable", "Signal", "Variant",
    )

    private val shaderKeywords = setOf(
        "shader_type", "render_mode", "uniform", "varying", "const", "struct",
        "void", "if", "else", "for", "while", "return", "discard", "in", "out", "inout",
        "float", "int", "uint", "bool", "vec2", "vec3", "vec4", "mat2", "mat3", "mat4",
        "sampler2D", "true", "false",
    )

    const val MAX_HIGHLIGHT_CHARS = 80_000

    fun highlight(
        text: String,
        language: SyntaxLanguage,
        tokens: AppTokens,
        findMatches: List<IntRange> = emptyList(),
        activeMatchIndex: Int = -1,
        bracketPair: Pair<Int, Int>? = null,
    ): AnnotatedString {
        if (text.isEmpty()) return AnnotatedString("")
        return buildAnnotatedString {
            append(text)
            if (text.length <= MAX_HIGHLIGHT_CHARS) {
                when (language) {
                    SyntaxLanguage.GDSCRIPT -> highlightGdScript(text, tokens)
                    SyntaxLanguage.TSCN, SyntaxLanguage.TRES, SyntaxLanguage.INI -> highlightIniOrScene(text, tokens)
                    SyntaxLanguage.JSON -> highlightJson(text, tokens)
                    SyntaxLanguage.SHADER -> highlightShader(text, tokens)
                    SyntaxLanguage.TEXT -> Unit
                }
            }

            // Highlight search matches
            findMatches.forEachIndexed { idx, range ->
                val start = range.first.coerceIn(0, text.length)
                val end = (range.last + 1).coerceIn(start, text.length)
                if (end > start) {
                    val bg = if (idx == activeMatchIndex) tokens.accentPrimary.copy(alpha = 0.5f) else tokens.editorFindMatch
                    addStyle(SpanStyle(background = bg), start, end)
                }
            }

            // Highlight matching brackets
            bracketPair?.let { (first, second) ->
                if (first in text.indices) {
                    addStyle(
                        SpanStyle(background = tokens.editorBracketMatch, fontWeight = FontWeight.Bold),
                        first,
                        first + 1,
                    )
                }
                if (second in text.indices) {
                    addStyle(
                        SpanStyle(background = tokens.editorBracketMatch, fontWeight = FontWeight.Bold),
                        second,
                        second + 1,
                    )
                }
            }
        }
    }

    private fun AnnotatedString.Builder.highlightGdScript(text: String, tokens: AppTokens) {
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                // Comment
                c == '#' -> {
                    val start = i
                    while (i < n && text[i] != '\n') i++
                    addStyle(SpanStyle(color = tokens.syntaxComment, fontStyle = FontStyle.Italic), start, i)
                }
                // Strings (supports single, double, triple)
                c == '"' || c == '\'' -> {
                    val start = i
                    val isTriple = i + 2 < n && text[i + 1] == c && text[i + 2] == c
                    i += if (isTriple) 3 else 1
                    while (i < n) {
                        if (text[i] == '\\' && i + 1 < n) {
                            i += 2
                            continue
                        }
                        if (isTriple && i + 2 < n && text[i] == c && text[i + 1] == c && text[i + 2] == c) {
                            i += 3
                            break
                        }
                        if (!isTriple && (text[i] == c || text[i] == '\n')) {
                            if (text[i] == c) i++
                            break
                        }
                        i++
                    }
                    addStyle(SpanStyle(color = tokens.syntaxString), start, i)
                }
                // Annotation (@onready, @export, etc.)
                c == '@' -> {
                    val start = i
                    i++
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    addStyle(SpanStyle(color = tokens.syntaxAnnotation, fontWeight = FontWeight.Medium), start, i)
                }
                // Node path ($Node or %Unique)
                c == '$' || (c == '%' && i + 1 < n && text[i + 1].isLetter()) -> {
                    val start = i
                    i++
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '/')) i++
                    addStyle(SpanStyle(color = tokens.syntaxNodePath), start, i)
                }
                // Numbers
                c.isDigit() -> {
                    val start = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '.' || text[i] == '_')) i++
                    addStyle(SpanStyle(color = tokens.syntaxNumber), start, i)
                }
                // Identifiers / Keywords / Types / Function calls
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    val word = text.substring(start, i)
                    when {
                        word in gdKeywords -> addStyle(
                            SpanStyle(color = tokens.syntaxKeyword, fontWeight = FontWeight.SemiBold),
                            start,
                            i,
                        )
                        word in gdTypes -> addStyle(
                            SpanStyle(color = tokens.syntaxType),
                            start,
                            i,
                        )
                        i < n && text[i] == '(' -> addStyle(
                            SpanStyle(color = tokens.syntaxFunction),
                            start,
                            i,
                        )
                    }
                }
                else -> i++
            }
        }
    }

    private fun AnnotatedString.Builder.highlightIniOrScene(text: String, tokens: AppTokens) {
        var lineStart = 0
        val n = text.length
        while (lineStart < n) {
            var lineEnd = text.indexOf('\n', lineStart)
            if (lineEnd == -1) lineEnd = n
            val line = text.substring(lineStart, lineEnd)
            val trimmed = line.trimStart()
            val leadingSpaces = line.length - trimmed.length

            when {
                trimmed.startsWith(";") || trimmed.startsWith("#") -> {
                    addStyle(
                        SpanStyle(color = tokens.syntaxComment, fontStyle = FontStyle.Italic),
                        lineStart,
                        lineEnd,
                    )
                }
                trimmed.startsWith("[") && trimmed.endsWith("]") -> {
                    addStyle(
                        SpanStyle(color = tokens.syntaxSection, fontWeight = FontWeight.Bold),
                        lineStart + leadingSpaces,
                        lineEnd,
                    )
                }
                else -> {
                    val eqIdx = line.indexOf('=')
                    if (eqIdx > 0) {
                        addStyle(
                            SpanStyle(color = tokens.syntaxType),
                            lineStart + leadingSpaces,
                            lineStart + eqIdx,
                        )
                    }
                    highlightStringsAndNumbers(text, lineStart + (if (eqIdx > 0) eqIdx + 1 else 0), lineEnd, tokens)
                }
            }
            lineStart = lineEnd + 1
        }
    }

    private fun AnnotatedString.Builder.highlightJson(text: String, tokens: AppTokens) {
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '"' -> {
                    val start = i
                    i++
                    while (i < n) {
                        if (text[i] == '\\' && i + 1 < n) {
                            i += 2
                            continue
                        }
                        if (text[i] == '"') {
                            i++
                            break
                        }
                        i++
                    }
                    // Look ahead past whitespace for ':' to distinguish keys
                    var j = i
                    while (j < n && text[j].isWhitespace()) j++
                    val isKey = j < n && text[j] == ':'
                    addStyle(
                        SpanStyle(color = if (isKey) tokens.syntaxType else tokens.syntaxString),
                        start,
                        i,
                    )
                }
                c.isDigit() || (c == '-' && i + 1 < n && text[i + 1].isDigit()) -> {
                    val start = i
                    i++
                    while (i < n && (text[i].isDigit() || text[i] in ".eE+-")) i++
                    addStyle(SpanStyle(color = tokens.syntaxNumber), start, i)
                }
                c.isLetter() -> {
                    val start = i
                    while (i < n && text[i].isLetter()) i++
                    val word = text.substring(start, i)
                    if (word == "true" || word == "false" || word == "null") {
                        addStyle(SpanStyle(color = tokens.syntaxKeyword, fontWeight = FontWeight.SemiBold), start, i)
                    }
                }
                else -> i++
            }
        }
    }

    private fun AnnotatedString.Builder.highlightShader(text: String, tokens: AppTokens) {
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '/' && i + 1 < n && text[i + 1] == '/' -> {
                    val start = i
                    while (i < n && text[i] != '\n') i++
                    addStyle(SpanStyle(color = tokens.syntaxComment, fontStyle = FontStyle.Italic), start, i)
                }
                c.isDigit() -> {
                    val start = i
                    while (i < n && (text[i].isDigit() || text[i] == '.' || text[i] == 'f')) i++
                    addStyle(SpanStyle(color = tokens.syntaxNumber), start, i)
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    val word = text.substring(start, i)
                    if (word in shaderKeywords) {
                        addStyle(SpanStyle(color = tokens.syntaxKeyword, fontWeight = FontWeight.SemiBold), start, i)
                    }
                }
                else -> i++
            }
        }
    }

    private fun AnnotatedString.Builder.highlightStringsAndNumbers(
        text: String,
        from: Int,
        to: Int,
        tokens: AppTokens,
    ) {
        var i = from
        while (i < to) {
            val c = text[i]
            when {
                c == '"' -> {
                    val start = i
                    i++
                    while (i < to) {
                        if (text[i] == '\\' && i + 1 < to) {
                            i += 2
                            continue
                        }
                        if (text[i] == '"') {
                            i++
                            break
                        }
                        i++
                    }
                    addStyle(SpanStyle(color = tokens.syntaxString), start, i)
                }
                c.isDigit() || (c == '-' && i + 1 < to && text[i + 1].isDigit()) -> {
                    val start = i
                    i++
                    while (i < to && (text[i].isDigit() || text[i] == '.' || text[i] == 'e')) i++
                    addStyle(SpanStyle(color = tokens.syntaxNumber), start, i)
                }
                c.isLetter() -> {
                    val start = i
                    while (i < to && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    val word = text.substring(start, i)
                    when (word) {
                        "true", "false", "null" -> addStyle(
                            SpanStyle(color = tokens.syntaxKeyword, fontWeight = FontWeight.SemiBold),
                            start,
                            i,
                        )
                        "ExtResource", "SubResource", "Vector2", "Vector3", "Color", "PackedStringArray", "NodePath" ->
                            addStyle(SpanStyle(color = tokens.syntaxFunction), start, i)
                    }
                }
                else -> i++
            }
        }
    }
}

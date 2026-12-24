package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.EditorTab
import com.example.data.FindReplaceState
import com.example.data.SyntaxLanguage
import com.example.editor.CodeEditorUtils
import com.example.editor.OfflineSmartTools
import com.example.editor.SyntaxHighlighter
import com.example.ui.components.PillButton
import com.example.ui.components.PillButtonVariant
import com.example.ui.components.PillIconButton
import com.example.ui.theme.GDScriptPadTheme
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun CodeEditorPane(
    tab: EditorTab,
    fontSizeSp: Float,
    showLineNumbers: Boolean,
    wordWrap: Boolean,
    findReplace: FindReplaceState,
    onTextChanged: (text: String, cursor: Int, selectionEnd: Int) -> Unit,
    onUpdateFind: (query: String, replacement: String, useRegex: Boolean, caseSensitive: Boolean) -> Unit,
    onStepFind: (Int) -> Unit,
    onReplaceAll: () -> Unit,
    onCloseFind: () -> Unit,
    onJumpToLine: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val tokens = GDScriptPadTheme.tokens
    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()

    val lineHeightSp = (fontSizeSp * 1.55f).sp
    val codeTextStyle = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = fontSizeSp.sp,
        lineHeight = lineHeightSp,
        color = tokens.syntaxDefault,
    )

    val lineCount = remember(tab.content) {
        if (tab.content.isEmpty()) 1 else tab.content.count { it == '\n' } + 1
    }
    val (cursorLine, _) = remember(tab.content, tab.cursorIndex) {
        CodeEditorUtils.cursorLineAndColumn(tab.content, tab.cursorIndex)
    }
    val bracketPair = remember(tab.content, tab.cursorIndex) {
        CodeEditorUtils.findMatchingBracket(tab.content, tab.cursorIndex)
    }
    val diagnostics = remember(tab.language, tab.content) {
        if (tab.language == SyntaxLanguage.GDSCRIPT) OfflineSmartTools.analyzeGdScript(tab.content)
        else emptyList()
    }
    var diagnosticsExpanded by remember { mutableStateOf(false) }
    val snippetSuggestions = remember(tab.language, tab.content, tab.cursorIndex) {
        if (tab.language == SyntaxLanguage.GDSCRIPT) {
            OfflineSmartTools.suggestGdScriptSnippets(tab.content, tab.cursorIndex)
        } else {
            emptyList()
        }
    }

    val gutterText = remember(lineCount, cursorLine, tokens.accentPrimary, tokens.textSecondary) {
        androidx.compose.ui.text.buildAnnotatedString {
            val activeColor = tokens.accentPrimary
            val mutedColor = tokens.textSecondary.copy(alpha = 0.5f)
            for (lineNum in 1..lineCount) {
                val start = length
                append(lineNum.toString())
                if (lineNum < lineCount) append('\n')
                if (lineNum == cursorLine) {
                    addStyle(
                        androidx.compose.ui.text.SpanStyle(
                            color = activeColor,
                            fontWeight = FontWeight.Bold,
                        ),
                        start,
                        length,
                    )
                } else {
                    addStyle(
                        androidx.compose.ui.text.SpanStyle(color = mutedColor),
                        start,
                        length,
                    )
                }
            }
        }
    }

    val visualTransformation = remember(
        tab.language,
        tokens,
        findReplace.visible,
        findReplace.matches,
        findReplace.activeMatchIndex,
        bracketPair,
    ) {
        VisualTransformation { annotated ->
            val highlighted = SyntaxHighlighter.highlight(
                text = annotated.text,
                language = tab.language,
                tokens = tokens,
                findMatches = if (findReplace.visible) findReplace.matches else emptyList(),
                activeMatchIndex = if (findReplace.visible) findReplace.activeMatchIndex else -1,
                bracketPair = bracketPair,
            )
            TransformedText(highlighted, OffsetMapping.Identity)
        }
    }

    val desiredSelection = TextRange(
        tab.cursorIndex.coerceIn(0, tab.content.length),
        tab.selectionEnd.coerceIn(0, tab.content.length),
    )
    val localFieldValue = remember(tab.id) {
        androidx.compose.runtime.mutableStateOf(
            TextFieldValue(text = tab.content, selection = desiredSelection),
        )
    }
    if (localFieldValue.value.text != tab.content || localFieldValue.value.selection != desiredSelection) {
        val nextComposition = if (localFieldValue.value.text == tab.content) localFieldValue.value.composition else null
        localFieldValue.value = TextFieldValue(
            text = tab.content,
            selection = desiredSelection,
            composition = nextComposition,
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.editorSurface),
    ) {
        // Collapsible Find & Replace floating pill card
        AnimatedVisibility(
            visible = findReplace.visible,
            enter = expandVertically(tween(180)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(150)) + fadeOut(tween(120)),
        ) {
            FindReplacePillBar(
                state = findReplace,
                onUpdate = onUpdateFind,
                onPrev = { onStepFind(-1) },
                onNext = { onStepFind(1) },
                onReplaceAll = onReplaceAll,
                onClose = onCloseFind,
            )
        }

        // Main scrolling code surface
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(verticalScroll),
            ) {
                if (showLineNumbers) {
                    Text(
                        text = gutterText,
                        style = codeTextStyle.copy(textAlign = TextAlign.End),
                        modifier = Modifier
                            .widthIn(min = 42.dp)
                            .fillMaxHeight()
                            .background(tokens.editorGutter)
                            .padding(start = 6.dp, end = 8.dp, top = 12.dp, bottom = 24.dp),
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(tokens.borderSubtle.copy(alpha = 0.5f)),
                    )
                }

                BasicTextField(
                    value = localFieldValue.value,
                    onValueChange = { value ->
                        localFieldValue.value = value
                        onTextChanged(
                            value.text,
                            value.selection.start,
                            value.selection.end,
                        )
                    },
                    textStyle = codeTextStyle,
                    cursorBrush = SolidColor(tokens.accentPrimary),
                    visualTransformation = visualTransformation,
                    modifier = Modifier
                        .weight(1f)
                        .then(if (!wordWrap) Modifier.horizontalScroll(horizontalScroll) else Modifier)
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .padding(bottom = 12.dp)
                        .testTag("code_editor_input"),
                )
            }
        }

        // Collapsible lightweight GDScript diagnostics bar
        if (diagnostics.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(14.dp),
                color = tokens.accentWarning.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, tokens.accentWarning.copy(alpha = 0.4f)),
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { diagnosticsExpanded = !diagnosticsExpanded },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${diagnostics.size} warning${if (diagnostics.size == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = tokens.accentWarning,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (diagnosticsExpanded) "Hide" else "Show",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                        )
                    }
                    AnimatedVisibility(visible = diagnosticsExpanded) {
                        Column(
                            modifier = Modifier.padding(top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            diagnostics.forEach { diag ->
                                Text(
                                    text = "L${diag.lineNumber}: ${diag.message}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textPrimary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onJumpToLine(diag.lineNumber) }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Rule-based GDScript snippet & block-close suggestion chips
        if (snippetSuggestions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tokens.bgBase)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                snippetSuggestions.forEach { suggestion ->
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                val start = suggestion.replaceStart.coerceIn(0, tab.content.length)
                                val end = suggestion.replaceEnd.coerceIn(start, tab.content.length)
                                val nextText = tab.content.substring(0, start) + suggestion.insertText + tab.content.substring(end)
                                val nextCursor = start + suggestion.insertText.length
                                onTextChanged(nextText, nextCursor, nextCursor)
                            },
                        shape = RoundedCornerShape(50),
                        color = tokens.accentInfo.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, tokens.accentInfo.copy(alpha = 0.5f)),
                    ) {
                        Text(
                            text = suggestion.label,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = tokens.accentInfo,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        // Mobile-first quick symbol pill strip
        val symbols = remember { listOf("    ", ":", "->", "(", ")", "[", "]", "{", "}", "\"", "$", "#") }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(tokens.bgBase)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            symbols.forEach { sym ->
                val label = if (sym == "    ") "TAB" else sym
                Surface(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            val start = tab.cursorIndex.coerceIn(0, tab.content.length)
                            val end = tab.selectionEnd.coerceIn(start, tab.content.length)
                            val nextText = tab.content.substring(0, start) + sym + tab.content.substring(end)
                            val nextCursor = start + sym.length
                            onTextChanged(nextText, nextCursor, nextCursor)
                        },
                    shape = RoundedCornerShape(50),
                    color = tokens.surfaceElevated,
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                ) {
                    Text(
                        text = label,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = tokens.textPrimary,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FindReplacePillBar(
    state: FindReplaceState,
    onUpdate: (query: String, replacement: String, useRegex: Boolean, caseSensitive: Boolean) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        color = tokens.surfaceElevated,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(50),
                    color = tokens.surfaceSecondary,
                    border = BorderStroke(
                        1.dp,
                        if (state.regexError != null) tokens.accentError else tokens.borderSubtle,
                    ),
                ) {
                    BasicTextField(
                        value = state.query,
                        onValueChange = { onUpdate(it, state.replacement, state.useRegex, state.caseSensitive) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = tokens.textPrimary),
                        cursorBrush = SolidColor(tokens.accentPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("find_input"),
                        decorationBox = { inner ->
                            if (state.query.isEmpty()) {
                                Text("Find…", color = tokens.textSecondary, style = MaterialTheme.typography.bodyMedium)
                            }
                            inner()
                        },
                    )
                }
                Text(
                    text = if (state.matches.isEmpty()) "0" else "${state.activeMatchIndex + 1}/${state.matches.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary,
                )
                PillIconButton(
                    icon = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "Previous match",
                    visualSize = 34.dp,
                    iconSize = 18.dp,
                    enabled = state.matches.isNotEmpty(),
                    onClick = onPrev,
                )
                PillIconButton(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Next match",
                    visualSize = 34.dp,
                    iconSize = 18.dp,
                    enabled = state.matches.isNotEmpty(),
                    onClick = onNext,
                )
                PillIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "Close find bar",
                    visualSize = 34.dp,
                    iconSize = 18.dp,
                    onClick = onClose,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(50),
                    color = tokens.surfaceSecondary,
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                ) {
                    BasicTextField(
                        value = state.replacement,
                        onValueChange = { onUpdate(state.query, it, state.useRegex, state.caseSensitive) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = tokens.textPrimary),
                        cursorBrush = SolidColor(tokens.accentPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("replace_input"),
                        decorationBox = { inner ->
                            if (state.replacement.isEmpty()) {
                                Text("Replace with…", color = tokens.textSecondary, style = MaterialTheme.typography.bodyMedium)
                            }
                            inner()
                        },
                    )
                }
                TogglePillChip(
                    label = ".*",
                    active = state.useRegex,
                    onClick = { onUpdate(state.query, state.replacement, !state.useRegex, state.caseSensitive) },
                )
                TogglePillChip(
                    label = "Aa",
                    active = state.caseSensitive,
                    onClick = { onUpdate(state.query, state.replacement, state.useRegex, !state.caseSensitive) },
                )
                PillButton(
                    text = "All",
                    variant = PillButtonVariant.Secondary,
                    enabled = state.matches.isNotEmpty(),
                    onClick = onReplaceAll,
                )
            }
            if (state.regexError != null) {
                Text(
                    text = state.regexError,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.accentError,
                )
            }
        }
    }
}

@Composable
private fun TogglePillChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    Surface(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = if (active) tokens.accentPrimary.copy(alpha = 0.22f) else tokens.surfaceSecondary,
        border = BorderStroke(1.dp, if (active) tokens.accentPrimary else tokens.borderSubtle),
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) tokens.accentPrimary else tokens.textSecondary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

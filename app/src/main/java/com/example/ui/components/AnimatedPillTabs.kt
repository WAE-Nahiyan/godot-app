package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.EditorTab
import com.example.data.SyntaxLanguage
import com.example.ui.theme.GDScriptPadTheme

@Composable
fun fileLanguageIconAndTint(language: SyntaxLanguage): Pair<androidx.compose.ui.graphics.vector.ImageVector, Color> {
    val tokens = GDScriptPadTheme.tokens
    return when (language) {
        SyntaxLanguage.GDSCRIPT -> Icons.Rounded.Code to tokens.tintScript
        SyntaxLanguage.TSCN -> Icons.Rounded.ViewInAr to tokens.tintScene
        SyntaxLanguage.TRES -> Icons.Rounded.ViewInAr to tokens.tintResource
        SyntaxLanguage.JSON -> Icons.Rounded.DataObject to tokens.tintJson
        SyntaxLanguage.INI -> Icons.Rounded.Settings to tokens.tintConfig
        SyntaxLanguage.SHADER -> Icons.Rounded.Code to tokens.tintMedia
        SyntaxLanguage.TEXT -> Icons.Rounded.Description to tokens.textSecondary
    }
}

/**
 * Scrollable pill tab strip with animated selection background, dirty dot, and close button.
 */
@Composable
fun AnimatedPillTabs(
    tabs: List<EditorTab>,
    activeTabId: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GDScriptPadTheme.tokens
    if (tabs.isEmpty()) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.bgBase)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("editor_tab_bar"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val selected = tab.id == activeTabId
            val bg by animateColorAsState(
                targetValue = if (selected) tokens.surfaceSecondary else tokens.surfaceElevated,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "tab_bg",
            )
            val border by animateColorAsState(
                targetValue = if (selected) tokens.accentPrimary.copy(alpha = 0.7f) else tokens.borderSubtle,
                animationSpec = tween(160),
                label = "tab_border",
            )
            val elevation by animateDpAsState(
                targetValue = if (selected) 3.dp else 0.dp,
                animationSpec = tween(160),
                label = "tab_elevation",
            )
            val (icon, tint) = fileLanguageIconAndTint(tab.language)

            Surface(
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable { onSelectTab(tab.id) }
                    .testTag("tab_${tab.name}"),
                shape = RoundedCornerShape(50),
                color = bg,
                border = BorderStroke(1.dp, border),
                tonalElevation = elevation,
            ) {
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) tint else tint.copy(alpha = 0.7f),
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tab.name,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) tokens.textPrimary else tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (tab.isDirty) {
                        Spacer(Modifier.width(6.dp))
                        AnimatedDirtyDot(visible = true, size = 7.dp)
                    }
                    Spacer(Modifier.width(2.dp))
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable { onCloseTab(tab.id) }
                            .testTag("close_tab_${tab.name}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close ${tab.name}",
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

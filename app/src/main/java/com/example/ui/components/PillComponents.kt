package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.GDScriptPadTheme

enum class PillButtonVariant {
    Primary,
    Secondary,
    Success,
    Danger,
    Ghost,
}

/**
 * Reusable pill-shaped button with spring press scale, loading spinner, and min 48dp touch target.
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    variant: PillButtonVariant = PillButtonVariant.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    testTag: String? = null,
) {
    val tokens = GDScriptPadTheme.tokens
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled && !loading) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh,
        ),
        label = "pill_btn_scale",
    )

    val containerColor = when (variant) {
        PillButtonVariant.Primary -> tokens.accentPrimary
        PillButtonVariant.Secondary -> tokens.surfaceSecondary
        PillButtonVariant.Success -> tokens.accentSuccess
        PillButtonVariant.Danger -> tokens.accentError
        PillButtonVariant.Ghost -> Color.Transparent
    }
    val contentColor = when (variant) {
        PillButtonVariant.Primary -> tokens.textPrimary
        PillButtonVariant.Secondary -> tokens.textPrimary
        PillButtonVariant.Success -> tokens.bgBase
        PillButtonVariant.Danger -> tokens.textPrimary
        PillButtonVariant.Ghost -> tokens.textSecondary
    }
    val border = when (variant) {
        PillButtonVariant.Secondary -> BorderStroke(1.dp, tokens.borderSubtle)
        PillButtonVariant.Ghost -> BorderStroke(1.dp, tokens.borderSubtle.copy(alpha = 0.6f))
        else -> null
    }

    val animatedContainer by animateColorAsState(
        targetValue = if (enabled) containerColor else tokens.surfaceSecondary.copy(alpha = 0.55f),
        animationSpec = tween(160),
        label = "pill_btn_bg",
    )
    val animatedContent by animateColorAsState(
        targetValue = if (enabled) contentColor else tokens.textSecondary.copy(alpha = 0.5f),
        animationSpec = tween(160),
        label = "pill_btn_fg",
    )

    Surface(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .minimumInteractiveComponentSize()
            .defaultMinSize(minHeight = 48.dp)
            .scale(scale)
            .clip(RoundedCornerShape(50))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = animatedContent.copy(alpha = 0.25f)),
                enabled = enabled && !loading,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(50),
        color = animatedContainer,
        contentColor = animatedContent,
        border = border,
        tonalElevation = if (variant == PillButtonVariant.Secondary) 2.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = animatedContent,
                )
                Spacer(modifier = Modifier.width(8.dp))
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = animatedContent,
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = animatedContent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Circular pill icon button preserving a 48dp minimum touch target and spring press physics.
 */
@Composable
fun PillIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    showBadgeDot: Boolean = false,
    badgeColor: Color = GDScriptPadTheme.tokens.accentPrimary,
    containerColor: Color = GDScriptPadTheme.tokens.surfaceSecondary,
    iconTint: Color = GDScriptPadTheme.tokens.textPrimary,
    visualSize: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    testTag: String? = null,
) {
    val tokens = GDScriptPadTheme.tokens
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.90f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh,
        ),
        label = "pill_icon_scale",
    )
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> containerColor.copy(alpha = 0.35f)
            highlighted -> tokens.accentPrimary.copy(alpha = 0.22f)
            else -> containerColor
        },
        animationSpec = tween(150),
        label = "pill_icon_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (highlighted && enabled) tokens.accentPrimary.copy(alpha = 0.65f) else tokens.borderSubtle,
        animationSpec = tween(150),
        label = "pill_icon_border",
    )

    Box(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .size(48.dp)
            .scale(scale)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, radius = 24.dp),
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(visualSize),
            shape = CircleShape,
            color = bg,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    modifier = Modifier.size(iconSize),
                    tint = if (enabled) {
                        if (highlighted) tokens.accentPrimary else iconTint
                    } else {
                        tokens.textSecondary.copy(alpha = 0.4f)
                    },
                )
            }
        }
        if (showBadgeDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 6.dp)
                    .size(9.dp)
                    .background(badgeColor, CircleShape),
            )
        }
    }
}

/**
 * Animated Run/Stop pill button that morphs between emerald Play and pulsing crimson Stop states.
 */
@Composable
fun RunStopMorphButton(
    isRunning: Boolean,
    isPreparing: Boolean,
    enabled: Boolean,
    onRun: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    testTag: String = "run_stop_button",
) {
    val tokens = GDScriptPadTheme.tokens
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh,
        ),
        label = "run_stop_press",
    )

    val pulseTransition = rememberInfiniteTransition(label = "running_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.78f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "running_pulse_alpha",
    )

    val targetBg = when {
        !enabled -> tokens.surfaceSecondary.copy(alpha = 0.6f)
        isRunning -> tokens.accentPrimary
        else -> tokens.accentSuccess
    }
    val targetFg = when {
        !enabled -> tokens.textSecondary.copy(alpha = 0.5f)
        isRunning -> tokens.textPrimary
        else -> tokens.bgBase
    }
    val bgColor by animateColorAsState(targetBg, tween(220), label = "run_stop_bg")
    val fgColor by animateColorAsState(targetFg, tween(220), label = "run_stop_fg")

    Surface(
        modifier = modifier
            .testTag(testTag)
            .minimumInteractiveComponentSize()
            .defaultMinSize(minHeight = 40.dp)
            .scale(pressScale)
            .alpha(if (isRunning) pulseAlpha else 1f)
            .clip(RoundedCornerShape(50))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = fgColor.copy(alpha = 0.25f)),
                enabled = enabled && !isPreparing,
                onClick = { if (isRunning) onStop() else onRun() },
            ),
        shape = RoundedCornerShape(50),
        color = bgColor,
        contentColor = fgColor,
    ) {
        AnimatedContent(
            targetState = Triple(isRunning, isPreparing, compact),
            transitionSpec = {
                (fadeIn(tween(180)) + scaleIn(initialScale = 0.88f, animationSpec = tween(180)))
                    .togetherWith(fadeOut(tween(140)) + scaleOut(targetScale = 0.88f, animationSpec = tween(140)))
            },
            label = "run_stop_morph",
        ) { (running, preparing, isCompact) ->
            Row(
                modifier = Modifier.padding(horizontal = if (isCompact) 12.dp else 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                when {
                    preparing -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = fgColor,
                        )
                        if (!isCompact) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Starting",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    running -> {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Stop Godot preview",
                            modifier = Modifier.size(18.dp),
                            tint = fgColor,
                        )
                        if (!isCompact) {
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Stop",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Run Godot preview",
                            modifier = Modifier.size(18.dp),
                            tint = fgColor,
                        )
                        if (!isCompact) {
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Run",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Animated dirty/unsaved dot indicator.
 */
@Composable
fun AnimatedDirtyDot(
    visible: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp,
    color: Color = GDScriptPadTheme.tokens.accentPrimary,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = scaleIn(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(150)),
        exit = scaleOut(tween(120)) + fadeOut(tween(120)),
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .background(color, CircleShape),
        )
    }
}

enum class SnackbarTone { Info, Success, Warning, Error }

data class PillSnackbarData(
    val message: String,
    val tone: SnackbarTone = SnackbarTone.Info,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val id: Long = System.nanoTime(),
)

/**
 * Floating pill-shaped snackbar with slide + fade animation.
 */
@Composable
fun FloatingPillSnackbar(
    data: PillSnackbarData?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GDScriptPadTheme.tokens
    AnimatedVisibility(
        visible = data != null,
        modifier = modifier,
        enter = slideInVertically(
            initialOffsetY = { it / 2 },
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        ) + fadeIn(tween(180)),
        exit = slideOutVertically(targetOffsetY = { it / 2 }, animationSpec = tween(160)) + fadeOut(tween(150)),
    ) {
        if (data != null) {
            val accent = when (data.tone) {
                SnackbarTone.Info -> tokens.accentInfo
                SnackbarTone.Success -> tokens.accentSuccess
                SnackbarTone.Warning -> tokens.accentWarning
                SnackbarTone.Error -> tokens.accentError
            }
            val icon = when (data.tone) {
                SnackbarTone.Info -> Icons.Rounded.Info
                SnackbarTone.Success -> Icons.Rounded.CheckCircle
                SnackbarTone.Warning -> Icons.Rounded.WarningAmber
                SnackbarTone.Error -> Icons.Rounded.ErrorOutline
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clickable(onClick = onDismiss)
                    .testTag("floating_snackbar"),
                shape = RoundedCornerShape(50),
                color = tokens.surfaceElevated.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                shadowElevation = 10.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = data.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (data.actionLabel != null && data.onAction != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = data.actionLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    data.onAction.invoke()
                                    onDismiss()
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

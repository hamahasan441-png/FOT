package com.fot.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.common.format.plainDigits
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme

enum class FotButtonVariant(val label: String) {
    PRIMARY("Primary"),
    SECONDARY("Secondary"),
    GHOST("Ghost"),
    DESTRUCTIVE("Destructive"),
}

enum class FotButtonSize(val height: Dp, val horizontalPadding: Dp) {
    SMALL(40.dp, 12.dp),
    MEDIUM(48.dp, 16.dp),
    LARGE(56.dp, 20.dp),

    /**
     * Dense toolbars and panels (V5 D03): a 32 dp visual, a 48 dp touch target
     * (`minimumInteractiveComponentSize`), and a [FotButton] `selected` state.
     */
    COMPACT(FotSpacing.xl, FotSpacing.xs),
}

/**
 * FOT button. One primary action per region. Disabled buttons must have an inline reason
 * nearby (the caller renders it). Loading keeps the label and blocks double submit.
 */
@Composable
fun FotButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: FotButtonVariant = FotButtonVariant.PRIMARY,
    size: FotButtonSize = FotButtonSize.MEDIUM,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null,
    testTag: String? = null,
    selected: Boolean = false,
) {
    if (size == FotButtonSize.COMPACT) {
        FotCompactButtonImpl(text, onClick, modifier, variant, enabled && !loading, selected, testTag)
        return
    }
    val colors = FotTheme.tokens.colors
    val active = enabled && !loading
    val contentColor = when (variant) {
        FotButtonVariant.PRIMARY -> colors.onAccent
        FotButtonVariant.SECONDARY -> colors.textPrimary
        FotButtonVariant.GHOST -> colors.accent
        FotButtonVariant.DESTRUCTIVE -> colors.negative
    }
    val containerColor = when (variant) {
        FotButtonVariant.PRIMARY -> colors.accent
        FotButtonVariant.SECONDARY -> colors.surfaceRaised
        FotButtonVariant.GHOST -> Color.Transparent
        FotButtonVariant.DESTRUCTIVE -> colors.negative.copy(alpha = 0.12f)
    }
    val disabledContent = colors.textMuted.copy(alpha = 0.75f)
    val disabledContainer = when (variant) {
        FotButtonVariant.PRIMARY -> colors.surfaceRaised
        FotButtonVariant.SECONDARY -> colors.surface
        FotButtonVariant.GHOST -> Color.Transparent
        FotButtonVariant.DESTRUCTIVE -> colors.surface
    }
    val padding = PaddingValues(horizontal = size.horizontalPadding, vertical = 0.dp)
    val buttonModifier = modifier
        .heightIn(min = FotSpacing.touchTarget)
        .height(size.height.coerceAtLeast(48.dp))
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
        .semantics {
            role = Role.Button
            if (loading) stateDescription = "Loading"
        }

    val content: @Composable RowScope.() -> Unit = {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = if (active) contentColor else disabledContent,
            )
            Spacer(Modifier.width(FotSpacing.xs))
        } else if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(FotSpacing.xs))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

    when (variant) {
        FotButtonVariant.PRIMARY -> Button(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = active,
            shape = RoundedCornerShape(FotRadii.control),
            contentPadding = padding,
            colors = ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = disabledContainer,
                disabledContentColor = disabledContent,
            ),
            content = content,
        )
        FotButtonVariant.GHOST -> TextButton(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = active,
            shape = RoundedCornerShape(FotRadii.control),
            contentPadding = padding,
            colors = ButtonDefaults.textButtonColors(
                contentColor = contentColor,
                disabledContentColor = disabledContent,
            ),
            content = content,
        )
        else -> OutlinedButton(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = active,
            shape = RoundedCornerShape(FotRadii.control),
            contentPadding = padding,
            border = BorderStroke(
                1.dp,
                when {
                    !active -> colors.borderSubtle
                    variant == FotButtonVariant.DESTRUCTIVE -> colors.negative.copy(alpha = 0.55f)
                    else -> colors.borderStrong
                },
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = disabledContainer,
                disabledContentColor = disabledContent,
            ),
            content = content,
        )
    }
}

@Composable
private fun FotCompactButtonImpl(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    variant: FotButtonVariant,
    enabled: Boolean,
    selected: Boolean,
    testTag: String?,
) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val shape = RoundedCornerShape(tokens.radius.control)
    val container = when {
        selected -> colors.accentSubtle
        variant == FotButtonVariant.PRIMARY -> colors.accent
        variant == FotButtonVariant.DESTRUCTIVE -> colors.negative.copy(alpha = 0.12f)
        else -> colors.surfaceOverlay
    }
    val border = when {
        selected -> colors.accent
        variant == FotButtonVariant.DESTRUCTIVE -> colors.negative.copy(alpha = 0.55f)
        else -> colors.borderStrong
    }
    val content = when {
        !enabled -> colors.textMuted
        selected -> colors.accent
        variant == FotButtonVariant.PRIMARY -> colors.onAccent
        variant == FotButtonVariant.DESTRUCTIVE -> colors.negative
        else -> colors.textPrimary
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .minimumInteractiveComponentSize()
            .heightIn(min = FotButtonSize.COMPACT.height)
            .semantics {
                role = Role.Button
                if (selected) stateDescription = "Selected"
            },
        shape = shape,
        color = container,
        border = BorderStroke(1.dp, border),
    ) {
        Box(Modifier.padding(horizontal = FotButtonSize.COMPACT.horizontalPadding, vertical = tokens.space.space2), contentAlignment = Alignment.Center) {
            Text(text, color = content, style = tokens.type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Icon-only action. Always needs a contentDescription; destructive actions must not be icon-only. */
@Composable
fun FotIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null,
    testTag: String? = null,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(FotSpacing.touchTarget)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        enabled = enabled,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                !enabled -> FotTheme.tokens.colors.textMuted.copy(alpha = 0.6f)
                tint != null -> tint
                else -> FotTheme.tokens.colors.textPrimary
            },
            modifier = Modifier.size(if (LocalFotDensity.current == FotDensity.DENSE) FotTheme.tokens.space.space5 else FotSpacing.iconButtonGlyph),
        )
    }
}

/** Surface panel with 12dp radius and 1dp border. Use [onClick] for an interactive card. */
@Composable
fun FotCard(
    modifier: Modifier = Modifier,
    background: Color? = null,
    borderColor: Color? = null,
    padding: Dp = FotSpacing.md,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = FotTheme.tokens.colors
    val shape = RoundedCornerShape(FotRadii.card)
    val border = BorderStroke(1.dp, borderColor ?: colors.borderSubtle)
    val bg = background ?: colors.surface
    val inner: @Composable () -> Unit = {
        Box(modifier = Modifier.padding(padding)) { content() }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            enabled = enabled,
            shape = shape,
            color = bg,
            border = border,
            content = inner,
        )
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = bg,
            border = border,
            content = inner,
        )
    }
}

/** Eyebrow label + title + optional trailing content. */
@Composable
fun FotSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (eyebrow != null) {
                Text(
                    text = eyebrow.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accent,
                )
                Spacer(Modifier.height(2.dp))
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
        }
        if (trailing != null) {
            Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
        }
    }
}

/**
 * Labelled text input with persistent label, inline error text and 48dp minimum height. One-line fields hold
 * numbers, dates and symbols, so they read the digits of every keyboard as 0–9.
 */
@Composable
fun FotTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    errorText: String? = null,
    supportingText: String? = null,
    leadingIcon: ImageVector? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    testTag: String? = null,
) {
    val colors = FotTheme.tokens.colors
    OutlinedTextField(
        value = value,
        onValueChange = if (singleLine) { { onValueChange(plainDigits(it)) } } else onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FotSpacing.touchTarget)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        enabled = enabled,
        singleLine = singleLine,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = colors.textMuted) } },
        isError = errorText != null,
        supportingText = when {
            errorText != null -> { { Text(errorText) } }
            supportingText != null -> { { Text(supportingText) } }
            else -> null
        },
        leadingIcon = leadingIcon?.let { { Icon(it, contentDescription = null) } },
        keyboardOptions = keyboardOptions,
        shape = RoundedCornerShape(FotRadii.control),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary,
            disabledTextColor = colors.textMuted,
            focusedBorderColor = colors.accent,
            unfocusedBorderColor = colors.borderStrong,
            disabledBorderColor = colors.borderSubtle,
            focusedLabelColor = colors.accent,
            unfocusedLabelColor = colors.textSecondary,
            cursorColor = colors.accent,
            errorBorderColor = colors.negative,
            errorLabelColor = colors.negative,
            errorSupportingTextColor = colors.negative,
            focusedContainerColor = colors.surface,
            unfocusedContainerColor = colors.surface,
            disabledContainerColor = colors.surface,
        ),
    )
}

/** Search field with clear action. */
@Composable
fun FotSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
    testTag: String? = null,
) {
    val colors = FotTheme.tokens.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        singleLine = true,
        placeholder = { Text(placeholder, color = colors.textMuted) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = if (value.isNotEmpty()) {
            {
                IconButton(onClick = { onClear?.invoke(); onValueChange("") }) {
                    Icon(Icons.Filled.Close, contentDescription = "Clear search")
                }
            }
        } else {
            null
        },
        shape = RoundedCornerShape(FotRadii.control),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary,
            focusedBorderColor = colors.accent,
            unfocusedBorderColor = colors.borderSubtle,
            cursorColor = colors.accent,
            focusedContainerColor = colors.surface,
            unfocusedContainerColor = colors.surface,
        ),
    )
}

/**
 * Label/value row with monospaced values for prices, limits and IDs. Under [FotDensity.DENSE] the
 * row is tighter and the value is start-aligned so long values wrap under each other.
 */
@Composable
fun FotKeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color? = null,
    mono: Boolean = true,
) {
    val tokens = FotTheme.tokens
    if (LocalFotDensity.current == FotDensity.DENSE) {
        Row(modifier.fillMaxWidth().padding(vertical = tokens.space.space1), verticalAlignment = Alignment.Top) {
            Text(label, color = tokens.colors.textSecondary, style = tokens.type.label, modifier = Modifier.weight(0.46f))
            Text(value, color = valueColor ?: tokens.colors.textPrimary, style = if (mono) tokens.type.numericDense else tokens.type.label, modifier = Modifier.weight(0.54f))
        }
        return
    }
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textSecondary,
            modifier = Modifier.weight(0.42f),
        )
        Spacer(Modifier.width(FotSpacing.sm))
        Text(
            text = value,
            style = if (mono) FotTextStyles.numericSmall else MaterialTheme.typography.bodySmall,
            color = valueColor ?: tokens.colors.textPrimary,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.58f),
        )
    }
}

/** Small non-interactive inline tag. */
@Composable
fun FotTag(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(FotRadii.compact),
        color = FotTheme.tokens.colors.surfaceRaised,
        border = BorderStroke(1.dp, FotTheme.tokens.colors.borderSubtle),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color ?: FotTheme.tokens.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

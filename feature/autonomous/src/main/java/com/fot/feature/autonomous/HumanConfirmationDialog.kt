package com.fot.feature.autonomous

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.fot.core.autonomous.evolution.ConfirmationDialogOnly
import com.fot.core.autonomous.evolution.ConfirmationPurpose
import com.fot.core.autonomous.evolution.HumanConfirmation
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme

/** Actor label recorded with every confirmation issued on this device (no accounts in a local research app). */
const val LOCAL_ACTOR_LABEL = "local-user"

/**
 * V5 R07 confirmation panel, the only place that issues a [HumanConfirmation] (V5-DEC-07 (2c)).
 *
 * - Promotion: the person types [HumanConfirmation.PROMOTE_PHRASE]; the confirm button stays disabled until
 *   the phrase matches.
 * - Rollback: a required reason, then a two-step confirm that repeats the consequence text; the final button
 *   is destructive.
 *
 * It is drawn in the screen tree (not a platform dialog) so text entry stays testable, and nothing has
 * default focus on a confirm button (`06 §5.2`).
 */
@OptIn(ConfirmationDialogOnly::class)
@Composable
internal fun HumanConfirmationPanel(
    pending: PendingConfirmation,
    nowMs: () -> Long,
    onPromote: (HumanConfirmation) -> Unit,
    onRollback: (reason: String, HumanConfirmation) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    var phrase by remember(pending) { mutableStateOf("") }
    var reason by remember(pending) { mutableStateOf("") }
    var step by remember(pending) { mutableIntStateOf(0) }
    val rollback = pending.purpose == ConfirmationPurpose.ROLLBACK
    Column(
        modifier
            .fillMaxWidth()
            .border(tokens.space.space1, if (rollback) colors.negative else colors.accent, RoundedCornerShape(tokens.radius.control))
            .padding(tokens.space.space3)
            .testTag("governance_confirm_panel"),
        verticalArrangement = Arrangement.spacedBy(tokens.space.space2),
    ) {
        Text(
            if (rollback) "Confirm rollback to ${pending.targetVersionId}" else "Confirm promotion of ${pending.targetVersionId}",
            color = colors.textPrimary,
            style = tokens.type.body,
            fontWeight = FontWeight.SemiBold,
        )
        Text(pending.consequence, color = colors.textSecondary, style = tokens.type.caption, modifier = Modifier.testTag("governance_consequence"))
        pending.warnings.forEach { FotNotice(it, testTag = "governance_warning") }
        if (!rollback) {
            FotTextField(
                value = phrase,
                onValueChange = { phrase = it.take(40) },
                label = "Type ${HumanConfirmation.PROMOTE_PHRASE} to confirm",
                testTag = "governance_phrase",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
                FotButton(text = "Cancel", onClick = onCancel, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "governance_cancel")
                FotButton(
                    text = "Promote",
                    enabled = phrase.trim() == HumanConfirmation.PROMOTE_PHRASE,
                    onClick = {
                        HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, pending.targetVersionId, LOCAL_ACTOR_LABEL, phrase, stepsConfirmed = 1, atMs = nowMs())
                            ?.let(onPromote)
                    },
                    size = FotButtonSize.SMALL,
                    testTag = "governance_promote_confirm",
                )
            }
        } else {
            FotTextField(
                value = reason,
                onValueChange = { reason = it.take(200) },
                label = "Reason (required)",
                enabled = step == 0,
                testTag = "governance_reason",
            )
            if (step == 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
                    FotButton(text = "Cancel", onClick = onCancel, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "governance_cancel")
                    FotButton(
                        text = "Continue",
                        enabled = reason.isNotBlank(),
                        onClick = { step = 1 },
                        variant = FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        testTag = "governance_rollback_step1",
                    )
                }
            } else {
                Text(
                    "Step 2 of 2: ${pending.consequence}",
                    color = colors.negative,
                    style = tokens.type.caption,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("governance_rollback_step2_text"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
                    FotButton(text = "Back", onClick = { step = 0 }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "governance_rollback_back")
                    FotButton(
                        text = "Roll back",
                        onClick = {
                            HumanConfirmation.issue(ConfirmationPurpose.ROLLBACK, pending.targetVersionId, LOCAL_ACTOR_LABEL, phraseTyped = "", stepsConfirmed = HumanConfirmation.ROLLBACK_STEPS, atMs = nowMs())
                                ?.let { onRollback(reason.trim(), it) }
                        },
                        variant = FotButtonVariant.DESTRUCTIVE,
                        size = FotButtonSize.SMALL,
                        testTag = "governance_rollback_confirm",
                    )
                }
            }
        }
    }
}

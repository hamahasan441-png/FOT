package com.fot.core.autonomous.evolution

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Marks the one API that issues a [HumanConfirmation]. Opting in is a compile error unless the caller says
 * `@OptIn(ConfirmationDialogOnly::class)`. Only the confirmation dialog in the UI layer does that
 * (`feature/autonomous/.../HumanConfirmationDialog.kt`); a source scan test fails if any other main
 * source opts in (V5 R07, V5-DEC-07).
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Only the human confirmation dialog may issue a HumanConfirmation (V5 R07).",
)
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
annotation class ConfirmationDialogOnly

/** Marks the deprecated code-supplied confirmation phrase path, kept only so older tests compile. */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "The code-supplied promotion phrase is deprecated; production code must pass a HumanConfirmation (V5 R07).",
)
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class LegacyPhraseConfirmation

@Serializable
enum class ConfirmationPurpose { PROMOTE, ROLLBACK }

/**
 * V5 R07: proof that a person confirmed one promotion or one rollback in the confirmation dialog.
 *
 * - The constructor is private and the only factory, [issue], requires [ConfirmationDialogOnly].
 * - It is not `@Serializable`, so no tool, AI or file input can decode one. The version history keeps a
 *   [ConfirmationRecord] instead, which cannot be turned back into a token.
 * - Each token names its purpose and target version and is single-use in [StrategyVersionStore].
 *
 * Per V5-DEC-07 (2c): promotion needs the typed phrase [PROMOTE_PHRASE]; rollback needs a two-step
 * confirm that shows the consequence text ([ROLLBACK_STEPS] steps).
 */
class HumanConfirmation private constructor(
    val tokenId: String,
    val actorLabel: String,
    val phraseTyped: String,
    val atMs: Long,
    val purpose: ConfirmationPurpose,
    val targetVersionId: String,
) {
    fun record(): ConfirmationRecord = ConfirmationRecord(tokenId, purpose, actorLabel, targetVersionId, atMs)

    override fun toString(): String = "HumanConfirmation(${purpose.name} $targetVersionId by $actorLabel at $atMs)"

    companion object {
        const val PROMOTE_PHRASE = "PROMOTE"
        const val ROLLBACK_STEPS = 2
        const val MAX_ACTOR_LENGTH = 80

        /**
         * Issues a token, or returns null when the dialog input does not satisfy V5-DEC-07: blank actor or
         * target, a promotion whose typed phrase is not exactly [PROMOTE_PHRASE], or a rollback confirmed in
         * fewer than [ROLLBACK_STEPS] steps.
         */
        @ConfirmationDialogOnly
        fun issue(
            purpose: ConfirmationPurpose,
            targetVersionId: String,
            actorLabel: String,
            phraseTyped: String,
            stepsConfirmed: Int,
            atMs: Long,
        ): HumanConfirmation? {
            val actor = actorLabel.trim()
            if (actor.isEmpty() || actor.length > MAX_ACTOR_LENGTH || targetVersionId.isBlank() || atMs <= 0L) return null
            when (purpose) {
                ConfirmationPurpose.PROMOTE -> if (phraseTyped.trim() != PROMOTE_PHRASE) return null
                ConfirmationPurpose.ROLLBACK -> if (stepsConfirmed < ROLLBACK_STEPS) return null
            }
            return HumanConfirmation(UUID.randomUUID().toString(), actor, phraseTyped.trim(), atMs, purpose, targetVersionId)
        }
    }
}

/** What the version history stores about a confirmation. Decoding one never yields a [HumanConfirmation]. */
@Serializable
data class ConfirmationRecord(
    val tokenId: String,
    val purpose: ConfirmationPurpose,
    val actorLabel: String,
    val targetVersionId: String,
    val atMs: Long,
)

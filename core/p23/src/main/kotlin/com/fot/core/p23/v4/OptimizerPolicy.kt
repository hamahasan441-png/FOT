package com.fot.core.p23.v4

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One parameter the bounded optimizer may tune, with its owner-approved bounds (V5 R07, V5-DEC-07). */
@Serializable
data class OptimizerParameterPolicy(
    val parameter: String,
    val min: Double,
    val max: Double,
    val step: Double,
    val rationale: String,
    val approvedBy: String,
    val approvedAt: String,
)

@Serializable
data class OptimizerPolicyFile(
    val schemaVersion: Int,
    val policyVersion: String,
    val note: String = "",
    val parameters: List<OptimizerParameterPolicy>,
)

/**
 * V5 R07: the optimizer allowlist as a versioned policy file (`policy/optimizer_allowlist.json` on the
 * classpath). The optimizer refuses any key not listed here with `PARAMETER_NOT_ALLOWED`. Changing the file
 * is an owner decision (V5-DEC-07: owner-only additions, recorded with approvedBy and approvedAt).
 */
class OptimizerPolicy private constructor(val policyVersion: String, val parameters: List<OptimizerParameterPolicy>) {
    val keys: Set<String> get() = parameters.map { it.parameter }.toSet()

    fun entry(key: String): OptimizerParameterPolicy? = parameters.firstOrNull { it.parameter == key }

    sealed interface LoadResult {
        data class Ok(val policy: OptimizerPolicy) : LoadResult
        data class Invalid(val reason: String) : LoadResult
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val RESOURCE = "/policy/optimizer_allowlist.json"
        private val json = Json { ignoreUnknownKeys = false }

        /** Parses and validates a policy document; an invalid document yields [LoadResult.Invalid], never a partial policy. */
        fun parse(text: String): LoadResult {
            val file = runCatching { json.decodeFromString(OptimizerPolicyFile.serializer(), text) }
                .getOrElse { return LoadResult.Invalid("unreadable policy: ${it.message?.take(120)}") }
            if (file.schemaVersion != SCHEMA_VERSION) return LoadResult.Invalid("unsupported policy schema ${file.schemaVersion}")
            if (file.policyVersion.isBlank()) return LoadResult.Invalid("policyVersion missing")
            val problems = file.parameters.flatMap { p ->
                listOfNotNull(
                    "blank parameter".takeIf { p.parameter.isBlank() },
                    "${p.parameter}: bounds must be finite with min <= max".takeIf { !p.min.isFinite() || !p.max.isFinite() || p.min > p.max },
                    "${p.parameter}: step must be finite and positive".takeIf { !p.step.isFinite() || p.step <= 0.0 },
                    "${p.parameter}: approvedBy, approvedAt and rationale are required".takeIf { p.approvedBy.isBlank() || p.approvedAt.isBlank() || p.rationale.isBlank() },
                )
            } + listOfNotNull("duplicate parameters".takeIf { file.parameters.map { it.parameter }.distinct().size != file.parameters.size })
            if (problems.isNotEmpty()) return LoadResult.Invalid(problems.joinToString("; "))
            return LoadResult.Ok(OptimizerPolicy(file.policyVersion, file.parameters))
        }

        /** The policy shipped with the app. */
        fun bundled(): LoadResult {
            val text = OptimizerPolicy::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: return LoadResult.Invalid("policy resource $RESOURCE missing")
            return parse(text)
        }
    }
}

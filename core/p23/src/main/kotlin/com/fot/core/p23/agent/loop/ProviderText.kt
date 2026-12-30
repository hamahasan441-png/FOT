package com.fot.core.p23.agent.loop

/**
 * Last-mile filtering for free text. Backend permissions and pseudonymous evidence determine what
 * may leave the phone first. Never send a filename as an instruction or ask a model to do redaction.
 */
internal object ProviderText {
    private val secret = Regex("""(?i)\b(?:sk[-_](?:proj-)?|api[-_]|token[-_]|gh[pousr]_|AIza|xox[baprs]-)[a-zA-Z0-9._~+/-]{8,}={0,2}""")
    private val bearer = Regex("""(?i)\b(?:bearer|basic)\s+[a-z0-9._~+/-]+=*""")
    private val assignment = Regex("""(?i)(?:api[ _-]?key|access[ _-]?token|password|passphrase|secret|account[ _-]?(?:id|number)|authorization)["']?\s*[:=]\s*["']?[^"'\s&,;}{]{2,}""")
    private val privatePath = Regex("""(?:content://|file://|/data/(?:user|data)/|/storage/emulated/)[^\s"'<>]+""")
    private val controls = Regex("""[\u0000-\u0008\u000b\u000c\u000e-\u001f\u202a-\u202e\u2066-\u2069]""")
    fun clean(value: String): String {
        var safe = controls.replace(value, "")
        for (r in listOf(bearer, assignment, secret, privatePath)) safe = r.replace(safe, "[REDACTED]")
        return safe
    }
}

internal fun AgentPrompt.sanitized(): AgentPrompt = AgentPrompt(system, ProviderText.clean(user), tools.map { t ->
    AgentToolSpec(t.name, ProviderText.clean(t.description), t.fields.map { f ->
        f.copy(allowedValues = f.allowedValues.filter { it == ProviderText.clean(it) })
    }, t.state, t.quality, t.cost, t.readOnly)
}, turns.map { AgentTurn(it.id, it.ok, it.tool, it.args.mapValues { a -> ProviderText.clean(a.value) }, ProviderText.clean(it.result)) },
    ProviderText.clean(then))

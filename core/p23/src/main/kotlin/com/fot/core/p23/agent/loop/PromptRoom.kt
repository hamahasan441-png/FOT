package com.fot.core.p23.agent.loop

/**
 * What one request to a model may hold. A model of a provider reads far more than FOT sends. A model on the phone has a
 * few thousand tokens for the question and the answer together, so it gets shorter rules, fewer tools, which FOT chooses
 * by the words of the goal, and a state that takes what is left.
 */
class PromptRoom(
    /** Short rules, short descriptions, and tools that fit the goal. */
    val small: Boolean,
    val tools: Int,
    /** The longest result in full, and the first line of an older one, both as [size] counts. */
    val result: Int,
    val short: Int,
    /** A small request gives up tools before its state gets less than this. */
    val least: Int,
    val size: (String) -> Int,
    /** What the state may take beside these rules and tools. */
    val state: (system: String, tools: List<AgentToolSpec>) -> Int,
) {
    /** The start of [text] that takes at most [max], never half a character. */
    fun cut(text: String, max: Int): String {
        if (size(text) <= max) return text
        var low = 0
        var high = text.length
        // A longer start never takes less.
        while (low < high) { val mid = (low + high + 1) ushr 1; if (size(text.substring(0, mid)) <= max) low = mid else high = mid - 1 }
        while (low > 0 && text[low - 1].isHighSurrogate()) low--
        return text.substring(0, low)
    }

    companion object {
        val FULL = PromptRoom(false, AgentPrompts.MAX_TOOLS, 3_500, 260, 0, AgentPrompts::bytes) { _, _ -> AgentPrompts.MAX_STATE }
    }
}

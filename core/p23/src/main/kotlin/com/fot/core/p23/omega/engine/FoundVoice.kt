package com.fot.core.p23.omega.engine

/**
 * The engines that FOT found on this phone and that the owner gave a voice. All of them together are one family of
 * evidence. A side needs [WorldModel.AGREE] families, so however many there are, they can support a Buy or a Sell and
 * never make one alone.
 */
interface FoundVoice {
    /** Names the engines that speak, for the rules of a reading. Empty when none does. */
    val names: List<String>

    /** What they say at the last finished bar of [x], from nothing but the bars in it. */
    fun speak(x: EngineInput): List<Evidence>
}

package com.fot.core.p23.omega.ai.phone

/**
 * A count of tokens without the tokenizer of the model, meant to be rather too high than too low: one token for every four
 * Latin letters begun, for every three digits, every two marks and every two common letters of Arabic script, and two for
 * other characters. Against the tokenizer of LFM3 it was 1.1 to 1.7 times too high on requests of FOT, on texts of this
 * repository (99 of 100) and on Kurdish. When a request is too long all the same, the model says so and the next one is smaller.
 */
object PhoneTokens {
    private enum class Kind(val length: Int) { LETTERS(4), DIGITS(3), MARKS(2), ARABIC(2), OTHER(1) }

    fun count(text: String): Int {
        var tokens = 0
        var run = 0
        var before = Kind.OTHER
        for ((i, c) in text.withIndex()) {
            val kind = when (c) {
                in 'a'..'z', in 'A'..'Z' -> Kind.LETTERS
                in '0'..'9' -> Kind.DIGITS
                in '!'..'~' -> Kind.MARKS
                in '\u0621'..'\u064A' -> Kind.ARABIC
                else -> Kind.OTHER
            }
            // A capital inside a name such as InspectVolatility begins a new word.
            if (kind != before || c in 'A'..'Z' && text[i - 1] in 'a'..'z') run = 0
            before = kind
            tokens += when {
                kind != Kind.OTHER -> if (run % kind.length == 0) 1 else 0
                c == ' ' -> if (i > 0 && text[i - 1] == ' ') 1 else 0
                c.code < 0x80 -> 1
                else -> 2
            }
            run++
        }
        return tokens
    }
}

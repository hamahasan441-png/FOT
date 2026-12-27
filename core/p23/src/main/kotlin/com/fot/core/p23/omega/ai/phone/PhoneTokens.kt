package com.fot.core.p23.omega.ai.phone

/**
 * A count of tokens without the tokenizer of the model, meant to be rather too high than too low: a word of Latin letters is
 * one token for every four letters begun, a digit or a mark is one token, and other scripts count by the bytes that a
 * tokenizer falls back to. When a request is too long all the same, the model says so and the next one is made smaller.
 */
object PhoneTokens {
    fun count(text: String): Int {
        var tokens = 0
        var letters = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c in 'a'..'z' || c in 'A'..'Z') {
                // A capital inside a name such as InspectVolatility begins a new word.
                if (c in 'A'..'Z' && i > 0 && text[i - 1] in 'a'..'z') letters = 0
                if (letters % 4 == 0) tokens++
                letters++
            } else {
                letters = 0
                tokens += when {
                    c == ' ' -> if (i > 0 && text[i - 1] == ' ') 1 else 0
                    c.code < 0x80 -> 1
                    // The common letters of Arabic script are one token, the further ones of Kurdish can be two.
                    c in '\u0621'..'\u064A' -> 1
                    else -> 2
                }
            }
            i++
        }
        return tokens
    }
}

package com.fot.core.p23.marketdata.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Random

class RecordDecimalTest {
    private fun checkField(text: String) {
        val row = "1600000200000,$text,101.5"
        val start = row.indexOf(',') + 1
        val parsed = RecordDecimal.read(row, start, start + text.length)
        assertEquals(text, text.toDouble().toRawBits(), parsed.toRawBits())
    }

    @Test fun exactPricesAndFallbacksMatchPlatformBits() {
        listOf("0", "0.", "0.0", "00.00003", "1.1314537912831247", ".5", "1e-123", "3.5E+21", "1e308",
            "-0.0", "-1.0", "+0.1", " 12.35 ", "NaN", "Infinity", "0.000000000000000001",
            "9007199254740991", "9007199254740992", "9007199254740993", "9007199254740995",
            "999999999999999999", "9999999999999999999", "0.123456789012345678901").forEach(::checkField)
        val random = Random(6302)
        repeat(30_000) {
            val text = (random.nextLong().ushr(1) % 1_000_000_000_000_000_000L).toString()
            val point = random.nextInt(text.length) + 1
            checkField(text.take(point) + "." + text.drop(point))
            checkField((random.nextDouble() * 2.0).toString())
        }
    }

    @Test fun invalidFieldsStillFail() {
        for (text in listOf("", ".", "1..2", "1.0.0", "1x", "4E", "--3")) {
            assertThrows(NumberFormatException::class.java) { RecordDecimal.read(",$text,", 1, 1 + text.length) }
        }
    }
}

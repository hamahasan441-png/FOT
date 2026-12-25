package com.fot.core.common

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CancellationException

class HandledErrorsTest {
    @After fun forget() = HandledErrors.clear()

    @Test fun `the same error is counted and the newest comes first`() {
        HandledErrors.note("Saving", IOException("disk is full"), nowMs = 10)
        HandledErrors.note("Reading", IOException("gone"), nowMs = 20)
        HandledErrors.note("Saving", IOException("still full"), nowMs = 30)
        HandledErrors.note("Saving", IllegalStateException(), nowMs = 40)
        assertEquals(listOf(
            HandledError("Saving", "IllegalStateException", "", 1, 40, 40),
            HandledError("Saving", "IOException", "still full", 2, 10, 30),
            HandledError("Reading", "IOException", "gone", 1, 20, 20),
        ), HandledErrors.all())
    }

    @Test fun `a caught error is kept and the result stays the same`() {
        assertNull(runCatching<Int> { error("broken") }.noted("Counting").getOrNull())
        assertEquals(7, runCatching { 7 }.noted("Counting").getOrNull())
        assertEquals("broken", HandledErrors.all().single().text)
    }

    @Test fun `work that was ended on purpose is no error`() {
        HandledErrors.note("Work", CancellationException("ended"))
        HandledErrors.note("Work", InterruptedException())
        assertTrue(HandledErrors.all().isEmpty())
    }

    @Test fun `it holds no secret and does not grow without end`() {
        HandledErrors.note("Asking", IOException("token=abc123 for owner@example.com"))
        val text = HandledErrors.all().single().text
        assertFalse(text, "abc123" in text || "owner@" in text)
        repeat(HandledErrors.MOST * 2) { HandledErrors.note("Place $it", IOException("x".repeat(5_000))) }
        val all = HandledErrors.all()
        assertEquals(HandledErrors.MOST, all.size)
        assertEquals("Place ${HandledErrors.MOST * 2 - 1}", all.first().place)
        assertTrue(all.all { it.text.length <= 200 })
    }
}

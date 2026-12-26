package com.fot.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {
    @Test
    fun `redacts bearer tokens and key assignments`() {
        val input = "Authorization: Bearer abc.def.ghi api_key=sk-supersecret12345 password=hunter2"
        val out = LogRedactor.redact(input)
        assertFalse(out.contains("abc.def.ghi"))
        assertFalse(out.contains("sk-supersecret12345"))
        assertFalse(out.contains("hunter2"))
        assertTrue(out.contains("[REDACTED]"))
    }

    @Test
    fun `redacts jwt emails and private key blocks`() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcdefghijklmnop"
        val pem = "-----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBg\n-----END PRIVATE KEY-----"
        val out = LogRedactor.redact("user a@b.com token $jwt $pem")
        assertFalse(out.contains(jwt))
        assertFalse(out.contains("a@b.com"))
        assertFalse(out.contains("MIIEvQIBADANBg"))
        assertTrue(out.contains("[REDACTED_JWT]"))
        assertTrue(out.contains("[REDACTED_PRIVATE_KEY]"))
    }

    @Test
    fun `redacts a key of google`() {
        val key = "AIza" + "Sy0123456789abcdefghijklmnopqrstuvw"
        val out = LogRedactor.redact("asked with $key today")
        assertFalse(out, out.contains(key))
        assertTrue(out.startsWith("asked with [REDACTED") && out.endsWith("today"))
    }

    @Test
    fun `keeps ordinary diagnostic text unchanged`() {
        val input = "Sync finished: 3 items, correlation=abc123"
        assertEquals(input, LogRedactor.redact(input))
    }

    @Test
    fun `secret wrapper never prints value`() {
        val s = Secret("top-secret")
        assertEquals("Secret([REDACTED])", s.toString())
        assertEquals("top-secret", s.reveal())
    }
}

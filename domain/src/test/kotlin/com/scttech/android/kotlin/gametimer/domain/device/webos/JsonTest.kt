package com.scttech.android.kotlin.gametimer.domain.device.webos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JsonTest {
    @Test
    fun `parses a TV reply`() {
        val map = Json.parseObject(
            """{"type":"response","id":"3","payload":{"returnValue":true,"mute":false,"n":-1.5e1,"list":[1,"a",null]}}""",
        )
        assertEquals("response", map["type"])
        @Suppress("UNCHECKED_CAST")
        val payload = map["payload"] as Map<String, Any?>
        assertEquals(true, payload["returnValue"])
        assertEquals(-15.0, payload["n"])
        assertEquals(listOf(1.0, "a", null), payload["list"])
    }

    @Test
    fun `round trips escapes and unicode`() {
        val original = mapOf("m" to "line\n\"quoted\" \\ \t é 日本 \u0001", "ok" to true, "n" to 5, "none" to null)
        val parsed = Json.parseObject(Json.write(original))
        assertEquals(original["m"], parsed["m"])
        assertEquals(5.0, parsed["n"])
        assertEquals(true, parsed["ok"])
    }

    @Test
    fun `reads unicode escapes`() {
        assertEquals("Aé", Json.parse("\"A\\u00e9\""))
    }

    @Test
    fun `writes whole numbers without a fraction`() {
        assertEquals("""{"id":7}""", Json.write(mapOf("id" to 7.0)))
    }

    @Test
    fun `rejects malformed input`() {
        for (bad in listOf("", "{", """{"a":}""", """{"a" 1}""", "[1,]x", "tru", """"open""", "{} extra")) {
            assertThrows(bad, Json.ParseException::class.java) { Json.parse(bad) }
        }
        assertThrows(Json.ParseException::class.java) { Json.parseObject("[1]") }
    }

    @Test
    fun `empty containers`() {
        assertEquals(emptyMap<String, Any?>(), Json.parseObject(" { } "))
        assertEquals(emptyList<Any?>(), Json.parse("[ ]"))
    }
}

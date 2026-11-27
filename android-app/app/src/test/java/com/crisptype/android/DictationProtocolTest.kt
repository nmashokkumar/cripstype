package com.crisptype.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationProtocolTest {
    @Test
    fun deriveWsUrl_convertsHttpAndHttps() {
        assertEquals(
            "wss://example.com/api/v1/meetings/transcribe",
            DictationProtocol.deriveWsUrl("https://example.com/"),
        )
        assertEquals(
            "ws://127.0.0.1:8000/api/v1/meetings/transcribe",
            DictationProtocol.deriveWsUrl("http://127.0.0.1:8000/api/v1/meetings/transcribe"),
        )
    }

    @Test
    fun classifyPackage_mapsAppsToCategories() {
        val wa = DictationProtocol.classifyPackage("com.whatsapp")
        assertEquals("WhatsApp", wa.appName)
        assertEquals("personal", wa.category)
        assertEquals("very_casual", wa.defaultStyle)

        val gmail = DictationProtocol.classifyPackage("com.google.android.gm")
        assertEquals("Gmail", gmail.appName)
        assertEquals("email", gmail.category)
        assertEquals("formal", gmail.defaultStyle)
    }

    @Test
    fun buildStartHandshake_serializesExpectedFields() {
        val json = JSONObject(
            DictationProtocol.buildStartHandshake("secret", "WhatsApp", "personal", "very_casual")
        )
        assertEquals("start", json.getString("type"))
        assertEquals("very_casual", json.getString("preset"))
        assertEquals("WhatsApp", json.getString("app_context"))
        assertEquals("secret", json.getString("api_key"))
    }

    @Test
    fun parseServerMessage_handlesReadyAndFinal() {
        assertNull(DictationProtocol.parseServerMessage("""{"status":"ready"}""").getOrThrow())

        val res = DictationProtocol.parseServerMessage(
            """{"is_final":true,"formatted_text":"Hello world.","raw_text":"uh hello world","filler_removed_count":1}"""
        ).getOrThrow()!!
        assertEquals("Hello world.", res.formattedText)
        assertEquals("uh hello world", res.rawText)
        assertEquals(1, res.fillerRemovedCount)

        val err = DictationProtocol.parseServerMessage("""{"status":"error","error":"Bad key"}""")
        assertTrue(err.isFailure)
    }
}

package com.crisptype.android

import android.text.InputType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationProtocolTest {
    @Test
    fun deriveWsAndBatchUrls_convertCleanly() {
        assertEquals(
            "wss://example.com/api/v1/meetings/transcribe",
            DictationProtocol.deriveWsUrl("https://example.com/"),
        )
        assertEquals(
            "https://example.com/api/v1/transcribe",
            DictationProtocol.deriveBatchTranscribeUrl("https://example.com/api/v1/meetings/transcribe"),
        )
        assertTrue(runCatching { DictationProtocol.deriveWsUrl("file:///etc/passwd") }.isFailure)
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
    fun buildStartHandshake_includesDictionaryAndPreset() {
        val json = JSONObject(
            DictationProtocol.buildStartHandshake(
                apiKey = "secret",
                appName = "WhatsApp",
                appCategory = "personal",
                preset = "very_casual",
                dictionary = listOf(DictionaryItem("1", "word", "Antigravity")),
            )
        )
        assertEquals("start", json.getString("type"))
        assertEquals("very_casual", json.getString("preset"))
        assertEquals("WhatsApp", json.getString("app_context"))
        assertEquals(1, json.getJSONArray("dictionary").length())
    }

    @Test
    fun parseServerMessage_handlesReadyAndFinal() {
        assertNull(DictationProtocol.parseServerMessage("""{"status":"ready"}""").getOrThrow())

        val res = DictationProtocol.parseServerMessage(
            """{"is_final":true,"formatted_text":"Hello world.","raw_text":"uh hello world","filler_removed_count":1,"duration_ms":1400}"""
        ).getOrThrow()!!
        assertEquals("Hello world.", res.formattedText)
        assertEquals("uh hello world", res.rawText)
        assertEquals(1, res.fillerRemovedCount)
        assertEquals(1400L, res.durationMs)

        val err = DictationProtocol.parseServerMessage("""{"status":"error","error":"Bad key"}""")
        assertTrue(err.isFailure)
    }

    @Test
    fun wavAndRms_produceValidHeaderAndBoundedBars() {
        val pcm = ByteArray(1024)
        val wav = DictationProtocol.encodeWavFromPcm(pcm)
        assertEquals(44 + 1024, wav.size)
        assertEquals('R'.code.toByte(), wav[0])
        assertEquals('W'.code.toByte(), wav[8])

        val bars = DictationProtocol.computeRmsBars(pcm)
        assertEquals(8, bars.size)
        assertTrue(bars.all { it in 0.18f..1.0f })

        val bars11 = DictationProtocol.computeRmsBars(pcm, barCount = 11, tick = 1)
        assertEquals(11, bars11.size)
        assertTrue(bars11.all { it in 0.18f..1.0f })
    }

    @Test
    fun bankingDetector_blocksRestrictedAppsAndPasswords() {
        assertTrue(BankingAppDetector.isRestrictedPackage("com.enstage.wibmo.hdfc"))
        assertTrue(BankingAppDetector.isRestrictedPackage("in.org.npci.upiapp"))
        assertTrue(BankingAppDetector.isRestrictedPackage("com.google.android.apps.nbu.paisa.user"))
        assertTrue(BankingAppDetector.isRestrictedPackage("com.phonepe.app"))
        assertTrue(BankingAppDetector.isRestrictedPackage("net.one97.paytm"))
        assertFalse(BankingAppDetector.isRestrictedPackage("com.whatsapp"))
        assertFalse(BankingAppDetector.isRestrictedPackage("com.google.android.gm"))

        assertTrue(
            BankingAppDetector.isPasswordInput(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            )
        )
        assertFalse(
            BankingAppDetector.isPasswordInput(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL
            )
        )
    }

    @Test
    fun stateCoordinator_hidesBubbleUnlessKeyboardOpenAndAppAllowed() {
        CrispStateCoordinator.setOverlayEnabled(true)
        CrispStateCoordinator.updateFocusState(
            inputFocused = true,
            keyboardVisible = false,
            activePackage = "com.whatsapp",
            isPasswordField = false,
            isRestrictedBankingApp = false,
        )
        // Even in WhatsApp, bubble MUST stay hidden until the soft keyboard is actually open
        assertFalse(CrispStateCoordinator.visibility.value.shouldShowBubble)

        CrispStateCoordinator.updateFocusState(keyboardVisible = true)
        assertTrue(CrispStateCoordinator.visibility.value.shouldShowBubble)

        CrispStateCoordinator.updateFocusState(activePackage = "com.motorola.launcher3")
        assertFalse(CrispStateCoordinator.visibility.value.shouldShowBubble)

        CrispStateCoordinator.updateFocusState(activePackage = "com.enstage.wibmo.hdfc")
        assertFalse(CrispStateCoordinator.visibility.value.shouldShowBubble)

        CrispStateCoordinator.updateFocusState(
            activePackage = "com.whatsapp",
            isRestrictedBankingApp = false,
            isPasswordField = true,
        )
        assertFalse(CrispStateCoordinator.visibility.value.shouldShowBubble)
    }

    @Test
    fun historyFifoOps_capsAt15AndReturnsEvictedEntries() {
        var list = emptyList<HistoryRecord>()
        val allEvicted = mutableListOf<String>()
        for (i in 1..17) {
            val rec = HistoryRecord(
                id = "h-$i",
                text = "Sample $i",
                rawText = "uh sample $i",
                appTag = "WhatsApp",
                contextUsed = "personal",
                styleUsed = "very_casual",
                timestampMs = i.toLong() * 1000L,
                durationMs = 1000L,
                fillerRemovedCount = 1,
                audioFileName = "h-$i.wav",
            )
            val (kept, evicted) = HistoryFifoOps.appendWithFifoLimit(list, rec)
            list = kept
            allEvicted.addAll(evicted.map { it.id })
        }
        assertEquals(15, list.size)
        assertEquals("h-17", list.first().id)
        assertEquals("h-3", list.last().id)
        assertEquals(listOf("h-1", "h-2"), allEvicted)
    }
}

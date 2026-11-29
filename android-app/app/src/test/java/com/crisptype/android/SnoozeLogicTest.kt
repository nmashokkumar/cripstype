package com.crisptype.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnoozeLogicTest {
    @Test
    fun `shake detector requires 2 deliberate peaks within window`() {
        val detector = SnoozeShakeDetector()
        // Normal gravity at rest: no trigger
        assertFalse(detector.onSample(0f, 9.81f, 0f, 1000L))
        // Single bump: should not trigger yet
        assertFalse(detector.onSample(28f, 9.81f, 0f, 1200L))
        // Second peak within 700ms: triggers!
        assertTrue(detector.onSample(-28f, 9.81f, 0f, 1450L))
        // Immediate third peak inside 1500ms cooldown: suppressed
        assertFalse(detector.onSample(30f, 9.81f, 0f, 1700L))
    }

    @Test
    fun `shake detector resets if second peak is too late`() {
        val detector = SnoozeShakeDetector()
        assertFalse(detector.onSample(28f, 9.81f, 0f, 1000L))
        // 900ms later (> 700ms window) -> treated as first peak again
        assertFalse(detector.onSample(28f, 9.81f, 0f, 1900L))
    }
}

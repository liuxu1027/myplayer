package com.example.myplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class PrivatePinHashTest {
    @Test
    fun saltedPbkdf2HashesVerifyAndDiffer() {
        val first = hashPin("123456")
        val second = hashPin("123456")

        assertNotEquals(first, second)
        assertTrue(first.startsWith("pbkdf2_"))
        assertTrue(verifyPinHash("123456", first))
        assertFalse(verifyPinHash("654321", first))
    }

    @Test
    fun legacySha256PinRemainsVerifiableForMigration() {
        val oldHash = legacySha256PinHash("1234")

        assertTrue(verifyPinHash("1234", oldHash))
        assertFalse(verifyPinHash("9999", oldHash))
    }

    @Test
    fun malformedStoredHashesFailClosed() {
        assertFalse(verifyPinHash("123456", "pbkdf2_sha256\\$999999999\\$bad\\$bad"))
        assertFalse(verifyPinHash("１２３４５６", hashPin("123456")))
    }

    @Test
    fun playbackTimeFormattingIsLocaleStable() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("01:02", formatTime(62f))
            assertEquals("01:01:01", formatTime(3661f))
        } finally {
            Locale.setDefault(previous)
        }
    }
}

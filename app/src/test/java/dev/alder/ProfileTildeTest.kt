package dev.alder

import android.view.KeyCharacterMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTildeTest {
    @Test fun keyboardPreservesHeightAndIncludesAllSpanishAccents() {
        assertEquals(5, ProfilesActivity.PROFILE_KEYBOARD_ROWS.size)
        ProfilesActivity.PROFILE_KEYBOARD_ROWS.forEach { row ->
            assertEquals("Each row must have 7 uniform columns", 7, row.length)
        }
        val all = ProfilesActivity.PROFILE_KEYBOARD_ROWS.joinToString("")
        for (ch in "abcdefghijklmnopqrstuvwxyzñáéíóúü") {
            assertTrue("Missing character $ch", ch in all)
        }
    }

    @Test fun normalizeAndInitialKeepAccentsIntact() {
        // Precomposed NFC
        assertEquals("Adán", normalizeProfileName("  Adán  "))
        assertEquals("Á", profileInitial("ángel"))
        assertEquals("Ñ", profileInitial("ñoño"))
        // Decomposed NFD ("A" + combining acute accent) must normalize so initial keeps the tilde
        assertEquals("Ángel", normalizeProfileName("A\u0301ngel"))
        assertEquals("Á", profileInitial("A\u0301ngel"))
        assertEquals("M", profileInitial("   "))
        assertEquals("M", profileInitial(null))
    }

    @Test fun hardwareKeyboardAcceptsAccentedUnicodeAndIgnoresDeadKeys() {
        assertEquals('á', profileTypedChar('á'.code))
        assertEquals('Á', profileTypedChar('Á'.code))
        assertEquals('ñ', profileTypedChar('ñ'.code))
        assertEquals('ü', profileTypedChar('ü'.code))
        assertNull(profileTypedChar(0))
        assertNull(profileTypedChar(10))
        assertNull(profileTypedChar(KeyCharacterMap.COMBINING_ACCENT or '\''.code))
    }
}

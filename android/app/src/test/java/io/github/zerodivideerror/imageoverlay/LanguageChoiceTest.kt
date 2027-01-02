package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageChoiceTest {
    /** Verify that stored language identifiers are stable across translations. */
    @Test
    fun `stored language identifiers are stable across translations`() {
        for (choice in LanguageChoice.entries) assertEquals(choice, LanguageChoice.fromKey(choice.key))
        assertEquals(LanguageChoice.SYSTEM, LanguageChoice.fromKey(null))
        assertEquals(LanguageChoice.SYSTEM, LanguageChoice.fromKey("unsupported"))
    }

    /** Verify that system language selects the first supported locale or Japanese. */
    @Test
    fun `system language selects the first supported locale or Japanese`() {
        assertEquals("en", LanguageChoice.SYSTEM.resolve(listOf("en", "ja")))
        assertEquals("ja", LanguageChoice.SYSTEM.resolve(listOf("ja", "en")))
        assertEquals("en", LanguageChoice.SYSTEM.resolve(listOf("fr", "en")))
        assertEquals("ja", LanguageChoice.SYSTEM.resolve(listOf("fr", "de")))
        assertEquals("ja", LanguageChoice.SYSTEM.resolve(emptyList()))
    }

    /** Verify that manual language selection overrides the device locale. */
    @Test
    fun `manual language selection overrides the device locale`() {
        assertEquals("ja", LanguageChoice.JAPANESE.resolve(listOf("en")))
        assertEquals("en", LanguageChoice.ENGLISH.resolve(listOf("ja")))
    }
}

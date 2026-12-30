package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageChoiceTest {
    @Test fun storedIdentifiersAreStable() {
        for (choice in LanguageChoice.entries) assertEquals(choice,LanguageChoice.fromKey(choice.key))
        assertEquals(LanguageChoice.SYSTEM,LanguageChoice.fromKey(null))
        assertEquals(LanguageChoice.SYSTEM,LanguageChoice.fromKey("unsupported"))
    }
    @Test fun systemSelectsFirstSupportedLanguageOrJapanese() {
        assertEquals("en",LanguageChoice.SYSTEM.resolve(listOf("en","ja")))
        assertEquals("ja",LanguageChoice.SYSTEM.resolve(listOf("ja","en")))
        assertEquals("en",LanguageChoice.SYSTEM.resolve(listOf("fr","en")))
        assertEquals("ja",LanguageChoice.SYSTEM.resolve(listOf("fr","de")))
        assertEquals("ja",LanguageChoice.SYSTEM.resolve(emptyList()))
    }
    @Test fun manualSelectionOverridesDeviceLanguage() {
        assertEquals("ja",LanguageChoice.JAPANESE.resolve(listOf("en")))
        assertEquals("en",LanguageChoice.ENGLISH.resolve(listOf("ja")))
    }
}

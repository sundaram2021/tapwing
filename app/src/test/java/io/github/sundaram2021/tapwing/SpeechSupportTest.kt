package io.github.sundaram2021.tapwing

import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSupportTest {
    @Test fun requireInstalledCommandLocale() {
        assertFalse(supportsCommandLocale(emptyList(), Locale.US))
        assertFalse(supportsCommandLocale(listOf("en-GB", "fr-FR"), Locale.US))
        assertTrue(supportsCommandLocale(listOf("fr-FR", "en-us"), Locale.US))
    }
}

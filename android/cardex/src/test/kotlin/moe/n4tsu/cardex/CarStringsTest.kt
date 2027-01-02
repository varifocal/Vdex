package moe.n4tsu.cardex

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class CarStringsTest {
    @Test fun resolvesEnglishVdexStringsRegardlessOfLocale() {
        listOf(
            Locale.ENGLISH,
            Locale.JAPANESE,
            Locale.KOREAN,
            Locale.FRENCH,
        ).forEach { locale ->
            assertEquals("Recover and retry", CarStrings.text(locale, "uiRecoverAndRetry"))
        }
    }

    @Test fun formatsValuesAfterLookupWithVdexBranding() {
        assertEquals(
            "Vdex could not be bound: value {1}",
            CarStrings.text(Locale.FRENCH, "uiDextopCouldNotBeBound0", "value {1}"),
        )
    }
}

package moe.n4tsu.dextop

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class InlineStringsTest {
    @Test fun resolvesEnglishAcrossAllRequestedLocales() {
        val locales = listOf(
            Locale.ENGLISH,
            Locale.JAPANESE,
            Locale.KOREAN,
            Locale.CHINESE,
            Locale.FRENCH,
            Locale.forLanguageTag("ru"),
            Locale.forLanguageTag("pt-BR"),
        )
        locales.forEach { locale ->
            assertEquals("Display scale", InlineStrings.pick(locale, "uiDisplayScale"))
        }
    }

    @Test fun formattingPreservesArgumentBracesAndPropertiesNewlines() {
        assertEquals("value {1} / next", InlineStrings.format("{0} / {1}", "value {1}", "next"))
        val message = InlineStrings.pick(Locale.ENGLISH, "uiReason0Diagnostics1Action2")
        assertEquals("Reason: why\nDiagnostics: data\nAction: retry", InlineStrings.format(message, "why", "data", "retry"))
    }
}

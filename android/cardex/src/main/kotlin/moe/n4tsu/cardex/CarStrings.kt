package moe.n4tsu.cardex

import android.content.Context
import java.util.Locale
import java.util.Properties

/** English UI text for the Vdex Car Companion phone UI, Parking, and Driving modes. */
internal object CarStrings {
    private val englishTable: Map<String, String> by lazy {
        val properties = Properties()
        CarStrings::class.java.getResourceAsStream("/moe/n4tsu/dextop/l10n/inline_en.properties")
            ?.bufferedReader(Charsets.UTF_8)?.use { properties.load(it) }
        properties.stringPropertyNames().associateWith { properties.getProperty(it) }
    }

    @Suppress("UNUSED_PARAMETER")
    fun text(context: Context, key: String, vararg args: Any?): String =
        text(Locale.ENGLISH, key, *args)

    @Suppress("UNUSED_PARAMETER")
    fun text(locale: Locale, key: String, vararg args: Any?): String {
        val template = englishTable[key] ?: key
        return Regex("\\{(\\d+)\\}").replace(template) { match ->
            args.getOrNull(match.groupValues[1].toInt())?.toString() ?: match.value
        }
    }
}

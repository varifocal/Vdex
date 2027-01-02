package moe.n4tsu.dextop

import java.util.Locale
import java.util.Properties

/** Resolves English UI catalog keys from `inline_en.properties`. */
internal object InlineStrings {
    private val englishTable: Map<String, String> by lazy {
        runCatching {
            val stream = InlineStrings::class.java.getResourceAsStream("/moe/n4tsu/dextop/l10n/inline_en.properties")
                ?: return@runCatching emptyMap()
            val properties = Properties()
            stream.bufferedReader(Charsets.UTF_8).use { properties.load(it) }
            properties.stringPropertyNames().associateWith { properties.getProperty(it) }
        }.getOrDefault(emptyMap())
    }

    @Suppress("UNUSED_PARAMETER")
    fun pick(locale: Locale, key: String): String = englishTable[key] ?: key

    /** Fills {0}, {1}… of a text chosen by [pick] (interpolated text is looked up as a template). */
    fun format(template: String, vararg args: Any?): String =
        Regex("""\{(\d+)\}""").replace(template) { m -> args.getOrNull(m.groupValues[1].toInt())?.toString() ?: m.value }
}

/** Resolves [key] from the English UI string catalog. */
internal fun localText(key: String, locale: Locale = Locale.ENGLISH) = InlineStrings.pick(locale, key)

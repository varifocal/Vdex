package moe.n4tsu.dextop.plasma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IconPackParserTest {
    @Test
    fun parsesComponentMappingsRelativeActivitiesAndPackageFallback() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <item component="ComponentInfo{com.android.chrome/com.google.android.apps.chrome.Main}" drawable="ic_chrome_pack" />
                <item component="ComponentInfo{org.mozilla.firefox/.App}" drawable="ic_firefox_pack" />
                <item component="InvalidEntry" drawable="ignored" />
            </resources>
        """.trimIndent()

        val parsed = AppFilterParser.parseXmlText(xml)
        assertEquals(
            "ic_chrome_pack",
            parsed.lookup("com.android.chrome", "com.google.android.apps.chrome.Main"),
        )
        assertEquals(
            "ic_chrome_pack",
            parsed.lookup("com.android.chrome", null),
        )
        assertEquals(
            "ic_firefox_pack",
            parsed.lookup("org.mozilla.firefox", ".App"),
        )
        assertEquals(
            "ic_firefox_pack",
            parsed.lookup("org.mozilla.firefox", "org.mozilla.firefox.App"),
        )
        assertNull(parsed.lookup("com.unknown.app", null))
    }
}

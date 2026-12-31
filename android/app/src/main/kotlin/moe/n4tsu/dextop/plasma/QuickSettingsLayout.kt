package moe.n4tsu.dextop.plasma

/**
 * Android 16/17-style Quick Settings tile layout model supporting a 4-column grid
 * of 1x1 compact icon tiles (span = 1) and 2x1 expanded pill tiles (span = 2).
 */
internal data class QsTileSpec(val id: String, val span: Int) {
    val clampedSpan: Int get() = if (span >= 2) 2 else 1
}

internal enum class QsCategory(val title: String, val symbol: String) {
    CONNECTIVITY("Connectivity", "wifi"),
    DISPLAY("Display", "brightness_high"),
    PRIVACY("Privacy", "shield"),
    ACCESSIBILITY("Accessibility", "accessibility_new"),
    UTILITIES("Utilities", "tune"),
}

internal object QuickSettingsLayout {
    const val COLUMNS = 4
    const val ROWS_PER_PAGE = 4

    val allTileIds = listOf(
        "wifi",
        "mobile_data",
        "bluetooth",
        "airplane",
        "hotspot",
        "nfc",
        "sync",
        "location",
        "cast",
        "torch",
        "auto_rotate",
        "night_light",
        "extra_dim",
        "dark_mode",
        "display",
        "mic",
        "camera",
        "color_inversion",
        "accessibility",
        "dnd",
        "battery_saver",
        "stay_awake",
        "screenshot",
        "screen_record",
        "calculator",
        "lock",
    )

    val defaultTiles = listOf(
        QsTileSpec("wifi", 1),
        QsTileSpec("mobile_data", 1),
        QsTileSpec("bluetooth", 2),
        QsTileSpec("auto_rotate", 1),
        QsTileSpec("airplane", 1),
        QsTileSpec("location", 1),
        QsTileSpec("hotspot", 1),
        QsTileSpec("battery_saver", 1),
        QsTileSpec("dnd", 1),
        QsTileSpec("night_light", 2),
        QsTileSpec("dark_mode", 2),
        QsTileSpec("mic", 1),
        QsTileSpec("camera", 1),
        QsTileSpec("screen_record", 1),
    )

    fun categoryOf(id: String): QsCategory = when (id) {
        "wifi", "mobile_data", "bluetooth", "airplane", "hotspot", "nfc", "sync", "cast" -> QsCategory.CONNECTIVITY
        "night_light", "extra_dim", "dark_mode", "auto_rotate", "display" -> QsCategory.DISPLAY
        "mic", "camera", "location", "lock" -> QsCategory.PRIVACY
        "accessibility", "color_inversion" -> QsCategory.ACCESSIBILITY
        else -> QsCategory.UTILITIES
    }

    fun tilesByCategory(): List<Pair<QsCategory, List<String>>> =
        QsCategory.entries.map { cat -> cat to allTileIds.filter { categoryOf(it) == cat } }
            .filter { it.second.isNotEmpty() }

    fun encode(tiles: List<QsTileSpec>): String =
        tiles.joinToString(",") { "${it.id}:${it.clampedSpan}" }

    fun decode(raw: String?): List<QsTileSpec> {
        if (raw.isNullOrBlank()) return defaultTiles
        val valid = allTileIds.toSet()
        val parsed = raw.split(',').mapNotNull { entry ->
            val lastColon = entry.lastIndexOf(':')
            val id = (if (lastColon > 0) entry.substring(0, lastColon) else entry).trim()
            if (id !in valid && !id.startsWith("oem:")) return@mapNotNull null
            val span = (if (lastColon > 0) entry.substring(lastColon + 1).toIntOrNull() else null)?.let { if (it >= 2) 2 else 1 } ?: 1
            QsTileSpec(id, span)
        }.distinctBy { it.id }
        return if (parsed.isEmpty()) defaultTiles else parsed
    }

    /** Packs tiles into rows of at most [columns] units without overflowing a row. */
    fun packRows(tiles: List<QsTileSpec>, columns: Int = COLUMNS): List<List<QsTileSpec>> {
        val rows = ArrayList<List<QsTileSpec>>()
        var current = ArrayList<QsTileSpec>()
        var used = 0
        for (tile in tiles) {
            val w = tile.clampedSpan.coerceAtMost(columns)
            if (used + w > columns && current.isNotEmpty()) {
                rows += current
                current = ArrayList()
                used = 0
            }
            current += tile.copy(span = w)
            used += w
            if (used == columns) {
                rows += current
                current = ArrayList()
                used = 0
            }
        }
        if (current.isNotEmpty()) rows += current
        return rows
    }

    fun toggleSize(tiles: List<QsTileSpec>, id: String): List<QsTileSpec> =
        tiles.map { if (it.id == id) it.copy(span = if (it.clampedSpan == 1) 2 else 1) else it }

    fun moveTile(tiles: List<QsTileSpec>, id: String, delta: Int): List<QsTileSpec> {
        val idx = tiles.indexOfFirst { it.id == id }
        if (idx < 0) return tiles
        val next = (idx + delta).coerceIn(0, tiles.lastIndex)
        if (next == idx) return tiles
        val copy = tiles.toMutableList()
        val item = copy.removeAt(idx)
        copy.add(next, item)
        return copy
    }

    fun removeTile(tiles: List<QsTileSpec>, id: String): List<QsTileSpec> {
        if (tiles.size <= 1) return tiles
        return tiles.filterNot { it.id == id }
    }

    /**
     * Resolves a stock Android / Samsung One UI `sysui_qs_tiles` token into a [QsTileSpec],
     * filtering out hardware features unavailable on this device.
     */
    fun resolveStockToken(
        rawToken: String,
        hasTelephony: Boolean = true,
        hasBluetooth: Boolean = true,
        hasTorch: Boolean = true,
        hasLocation: Boolean = true,
    ): QsTileSpec? {
        val token = rawToken.trim()
        if (token.isEmpty()) return null
        if (token.startsWith("custom(") && token.endsWith(")")) {
            val comp = token.substring(7, token.length - 1).trim()
            if (comp.contains("screenrecord", ignoreCase = true)) {
                return QsTileSpec("screen_record", 1)
            }
            if (comp.contains('/')) return QsTileSpec("oem:$comp", 1)
            return null
        }
        return when (token.lowercase()) {
            "wifi", "internet" -> QsTileSpec("wifi", 2)
            "cell", "mobiledata", "datausage", "mobile_data" -> if (hasTelephony) QsTileSpec("mobile_data", 1) else null
            "bt", "bluetooth" -> if (hasBluetooth) QsTileSpec("bluetooth", 2) else null
            "rotation", "rotationlock", "auto_rotate" -> QsTileSpec("auto_rotate", 1)
            "airplane", "airplanemode" -> QsTileSpec("airplane", 1)
            "location" -> if (hasLocation) QsTileSpec("location", 1) else null
            "hotspot", "wifihotspot" -> QsTileSpec("hotspot", 1)
            "nfc" -> QsTileSpec("nfc", 1)
            "sync", "autosync" -> QsTileSpec("sync", 1)
            "battery", "saver", "powermode", "battery_saver" -> QsTileSpec("battery_saver", 1)
            "dnd", "zen" -> QsTileSpec("dnd", 1)
            "reduce_brightness", "extradim", "extra_dim" -> QsTileSpec("extra_dim", 1)
            "inversion", "color_inversion" -> QsTileSpec("color_inversion", 1)
            "caffeine", "stay_awake" -> QsTileSpec("stay_awake", 1)
            "night", "bluelightfilter", "eyecomfortshield", "night_light" -> QsTileSpec("night_light", 2)
            "dark", "darkmode", "dark_mode" -> QsTileSpec("dark_mode", 2)
            "flashlight", "torch" -> if (hasTorch) QsTileSpec("torch", 1) else null
            "cast", "smartview", "allsharecast" -> QsTileSpec("cast", 1)
            "mictoggle", "mic" -> QsTileSpec("mic", 1)
            "cameratoggle", "camera" -> QsTileSpec("camera", 1)
            "screenrecord", "screenrecorder", "screen_record" -> QsTileSpec("screen_record", 1)
            "screenshot" -> QsTileSpec("screenshot", 1)
            else -> null
        }
    }

    fun addTile(tiles: List<QsTileSpec>, id: String, span: Int = 1): List<QsTileSpec> {
        if ((id !in allTileIds && !id.startsWith("oem:")) || tiles.any { it.id == id }) return tiles
        return tiles + QsTileSpec(id, if (span >= 2) 2 else 1)
    }

    fun availableToAdd(tiles: List<QsTileSpec>): List<String> {
        val active = tiles.map { it.id }.toSet()
        return allTileIds.filterNot { it in active }
    }
}

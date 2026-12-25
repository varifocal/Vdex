package moe.n4tsu.dextop.plasma

/** Launcher callbacks shared by Book's launcher, menus, and overview search. */
internal interface LauncherHost {
    val palette: PlasmaPalette
    fun apps(): List<PlasmaApp>
    fun favorites(): List<String>
    fun recent(): List<String>
    fun isFavorite(packageName: String): Boolean
    fun setFavorite(packageName: String, favorite: Boolean)
    fun isPinned(packageName: String): Boolean
    fun setPinned(packageName: String, pinned: Boolean)
    fun launch(packageName: String)
    fun openAppInfo(packageName: String)
    fun showMenu(items: List<MenuItem>, rawX: Float, rawY: Float)
    fun dismissPopup()
    fun leave(action: LeaveAction)
    fun openDesktopSettings()
    fun copyToClipboard(text: String)
}

internal enum class LeaveAction { SLEEP, RESTART, SHUTDOWN, LOGOUT, LOCK, SHOW_DIALOG }

internal data class MenuItem(
    val text: String,
    val glyph: Glyph? = null,
    val checked: Boolean? = null,
    val enabled: Boolean = true,
    val separatorBefore: Boolean = false,
    val header: Boolean = false,
    val submenu: List<MenuItem> = emptyList(),
    val action: () -> Unit = {},
)

/** Search matching shared by Book's launcher search and overview search. */
internal object PlasmaSearch {
    fun apps(host: LauncherHost, query: String): List<PlasmaApp> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return host.apps()
            .mapNotNull { app ->
                val label = app.label.lowercase()
                val score = when {
                    label == needle -> 0
                    label.startsWith(needle) -> 1
                    label.split(' ', '-', '_').any { it.startsWith(needle) } -> 2
                    label.contains(needle) -> 3
                    app.packageName.lowercase().contains(needle) -> 4
                    fuzzy(label, needle) -> 5
                    else -> null
                }
                score?.let { it to app }
            }
            .sortedWith(compareBy({ it.first }, { it.second.label.lowercase() }))
            .map { it.second }
    }

    private fun fuzzy(haystack: String, needle: String): Boolean {
        var index = 0
        needle.forEach { character ->
            index = haystack.indexOf(character, index)
            if (index < 0) return false
            index += 1
        }
        return true
    }

    /** Calculator runner: "=2*(3+4)" or a bare arithmetic expression. */
    fun calculate(query: String): String? {
        val expression = query.trim().removePrefix("=").trim()
        if (expression.isEmpty() || expression.none { it.isDigit() }) return null
        if (expression.none { it in "+-*/^%()" }) return null
        return runCatching {
            val value = Calculator(expression.replace('×', '*').replace('÷', '/').replace(',', '.')).parse()
            if (value.isNaN() || value.isInfinite()) null
            else if (value == Math.rint(value) && kotlin.math.abs(value) < 1e15) value.toLong().toString()
            else "%.10g".format(value).trimEnd('0').trimEnd('.')
        }.getOrNull()
    }

    private class Calculator(private val text: String) {
        private var position = 0

        fun parse(): Double {
            val value = expression()
            skipSpaces()
            check(position == text.length) { moe.n4tsu.dextop.localText("uiTrailingInput") }
            return value
        }

        private fun skipSpaces() { while (position < text.length && text[position] == ' ') position++ }

        private fun expression(): Double {
            var value = term()
            while (true) {
                skipSpaces()
                value = when (text.getOrNull(position)) {
                    '+' -> { position++; value + term() }
                    '-' -> { position++; value - term() }
                    else -> return value
                }
            }
        }

        private fun term(): Double {
            var value = power()
            while (true) {
                skipSpaces()
                value = when (text.getOrNull(position)) {
                    '*' -> { position++; value * power() }
                    '/' -> { position++; value / power() }
                    '%' -> { position++; value % power() }
                    else -> return value
                }
            }
        }

        private fun power(): Double {
            val base = unary()
            skipSpaces()
            if (text.getOrNull(position) == '^') {
                position++
                return Math.pow(base, power())
            }
            return base
        }

        private fun unary(): Double {
            skipSpaces()
            return when (text.getOrNull(position)) {
                '-' -> { position++; -unary() }
                '+' -> { position++; unary() }
                else -> primary()
            }
        }

        private fun primary(): Double {
            skipSpaces()
            if (text.getOrNull(position) == '(') {
                position++
                val value = expression()
                skipSpaces()
                check(text.getOrNull(position) == ')') { moe.n4tsu.dextop.localText("uiMissing") }
                position++
                return value
            }
            val start = position
            while (position < text.length && (text[position].isDigit() || text[position] == '.')) position++
            check(position > start) { moe.n4tsu.dextop.localText("uiNumberExpected") }
            return text.substring(start, position).toDouble()
        }
    }
}

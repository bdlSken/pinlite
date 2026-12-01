package dev.pierf.pinlite.data.local

/**
 * Sanitizes free-text user input into a safe SQLite FTS4 MATCH expression
 * so special characters (`-`, `:`, `"`, `*`, etc.) cannot trigger syntax errors.
 */
object FtsQuerySanitizer {

    private val tokenSeparatorRegex = Regex("[^\\p{L}\\p{Nd}_]+")

    fun toPrefixQuery(rawQuery: String): String? {
        val tokens = rawQuery
            .trim()
            .split(tokenSeparatorRegex)
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        // FTS4 richiede token* senza doppi apici per attivare il prefix matching.
        return tokens.joinToString(separator = " ") { token -> "$token*" }
    }
}

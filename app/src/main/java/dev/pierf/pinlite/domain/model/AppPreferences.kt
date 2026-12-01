package dev.pierf.pinlite.domain.model

enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

data class AppPreferences(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val gridColumns: Int = 2,
)

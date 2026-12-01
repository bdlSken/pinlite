package dev.pierf.pinlite

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pierf.pinlite.domain.model.AppPreferences
import dev.pierf.pinlite.ui.navigation.AppNavHost
import dev.pierf.pinlite.ui.theme.PinLiteTheme

class MainActivity : ComponentActivity() {

    private var pendingExternalUrl by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingExternalUrl = extractPinterestUrl(intent)

        val container = (application as PinLiteApplication).container

        setContent {
            val prefs by container.preferencesManager.preferences.collectAsStateWithLifecycle(
                initialValue = AppPreferences(),
            )
            PinLiteTheme(themeMode = prefs.themeMode) {
                AppNavHost(
                    container = container,
                    pendingExternalUrl = pendingExternalUrl,
                    onConsumeExternalUrl = { pendingExternalUrl = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractPinterestUrl(intent)?.let { url ->
            pendingExternalUrl = url
        }
    }

    private fun extractPinterestUrl(intent: Intent?): String? {
        if (intent == null) return null
        val candidate = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return null

        val urlMatch = PINTEREST_URL_REGEX.find(candidate)
        return urlMatch?.value
    }

    private companion object {
        val PINTEREST_URL_REGEX = Regex("https?://([a-z0-9-]+\\.)?(pinterest\\.com|pin\\.it)/\\S+", RegexOption.IGNORE_CASE)
    }
}

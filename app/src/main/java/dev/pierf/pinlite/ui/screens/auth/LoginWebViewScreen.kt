package dev.pierf.pinlite.ui.screens.auth

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.pierf.pinlite.data.auth.SessionManager
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginWebViewScreen(
    sessionManager: SessionManager,
    onLoginSuccess: () -> Unit,
    onFallbackImportClick: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isLoading by remember { mutableStateOf(true) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var sessionCaptured by remember { mutableStateOf(false) }

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
        }
    }

    fun tryCaptureSession(currentUrl: String?, forceCheck: Boolean) {
        if (sessionCaptured) return
        val rawCookies = CookieManager.getInstance().getCookie(PINTEREST_URL) ?: run {
            if (forceCheck) statusMessage = "Nessun cookie rilevato su pinterest.com."
            return
        }
        val cookies = parseCookieString(rawCookies)
        val sess = cookies[SessionManager.COOKIE_PINTEREST_SESS]
        val isAuthCookie = cookies[SessionManager.COOKIE_AUTH] == "1"
        val leftLoginPages = currentUrl != null &&
            currentUrl.contains("pinterest.com", ignoreCase = true) &&
            !currentUrl.contains("/login", ignoreCase = true) &&
            !currentUrl.contains("/signup", ignoreCase = true)

        if (!sess.isNullOrBlank() && (isAuthCookie || leftLoginPages || (forceCheck && isAuthCookie))) {
            sessionCaptured = true
            val csrf = cookies[SessionManager.COOKIE_CSRF_TOKEN]
            val extras = cookies.filterKeys { it == SessionManager.COOKIE_AUTH }
            scope.launch {
                sessionManager.saveSession(
                    pinterestSess = sess,
                    csrfToken = csrf,
                    extraCookies = extras,
                )
                onLoginSuccess()
            }
        } else if (forceCheck) {
            statusMessage = "Login non ancora completato. Se usi Google/Apple SSO, usa Importa cookie."
        }
    }

    DisposableEffect(webView) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (url.contains("accounts.google.", ignoreCase = true)) {
                    statusMessage = "Google blocca spesso il login in WebView: usa \"Importa cookie\" dalle Impostazioni."
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                isLoading = true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                isLoading = false
                tryCaptureSession(currentUrl = url, forceCheck = false)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                tryCaptureSession(currentUrl = url, forceCheck = false)
            }
        }

        webView.loadUrl(PINTEREST_LOGIN_URL)

        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
            ),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = statusMessage ?: "Accedi con email e password. Per Google/Apple SSO usa Importa cookie.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onFallbackImportClick) {
                        Text("Importa cookie")
                    }
                    TextButton(onClick = { tryCaptureSession(webView.url, forceCheck = true) }) {
                        Text("Verifica sessione")
                    }
                }
            }
        }

        if (isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private fun parseCookieString(raw: String): Map<String, String> {
    val map = linkedMapOf<String, String>()
    raw.split(';').forEach { part ->
        val idx = part.indexOf('=')
        if (idx > 0) {
            val name = part.substring(0, idx).trim()
            val value = part.substring(idx + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty()) {
                map[name] = value
            }
        }
    }
    return map
}

private const val PINTEREST_URL = "https://www.pinterest.com"
private const val PINTEREST_LOGIN_URL = "https://www.pinterest.com/login/"

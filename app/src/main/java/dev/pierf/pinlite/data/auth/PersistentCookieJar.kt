package dev.pierf.pinlite.data.auth

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap

class PersistentCookieJar(
    private val sessionManager: SessionManager,
    private val scope: CoroutineScope,
) : CookieJar {

    private val ephemeralCookies = ConcurrentHashMap<String, Cookie>()

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!isPinterestHost(url.host)) return emptyList()

        val now = System.currentTimeMillis()
        val merged = linkedMapOf<String, Cookie>()

        // Prima i cookie anonimi/ephemeral non scaduti.
        val iterator = ephemeralCookies.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val cookie = entry.value
            if (cookie.expiresAt < now) {
                iterator.remove()
            } else if (cookie.matches(url)) {
                merged[cookie.name] = cookie
            }
        }

        // I cookie della sessione autenticata hanno la priorità.
        sessionManager.currentCookiesSnapshot().forEach { (name, value) ->
            val cookie = Cookie.Builder()
                .name(name)
                .value(value)
                .domain(PINTEREST_ROOT_DOMAIN)
                .path("/")
                .secure()
                .build()
            merged[name] = cookie
        }

        return merged.values.toList()
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!isPinterestHost(url.host)) return

        val now = System.currentTimeMillis()
        var rotatedSess: String? = null
        var rotatedCsrf: String? = null

        cookies.forEach { cookie ->
            if (cookie.expiresAt < now || cookie.value.isEmpty()) {
                ephemeralCookies.remove(cookie.name)
            } else {
                ephemeralCookies[cookie.name] = cookie
                if (cookie.name == SessionManager.COOKIE_PINTEREST_SESS) {
                    rotatedSess = cookie.value
                } else if (cookie.name == SessionManager.COOKIE_CSRF_TOKEN) {
                    rotatedCsrf = cookie.value
                }
            }
        }

        if (rotatedSess != null || rotatedCsrf != null) {
            scope.launch {
                sessionManager.updateRotatedCookies(rotatedSess, rotatedCsrf)
            }
        }
    }

    fun currentCsrfToken(): String? {
        sessionManager.currentCookiesSnapshot()[SessionManager.COOKIE_CSRF_TOKEN]
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        val ephemeral = ephemeralCookies[SessionManager.COOKIE_CSRF_TOKEN] ?: return null
        return if (ephemeral.expiresAt >= System.currentTimeMillis()) ephemeral.value else null
    }

    fun clearEphemeralCookies() {
        ephemeralCookies.clear()
    }

    private fun isPinterestHost(host: String): Boolean {
        val lower = host.lowercase()
        return lower == PINTEREST_ROOT_DOMAIN || lower.endsWith(".$PINTEREST_ROOT_DOMAIN")
    }

    private companion object {
        const val PINTEREST_ROOT_DOMAIN = "pinterest.com"
    }
}

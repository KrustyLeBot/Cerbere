package app.cerbere.camera

import app.cerbere.security.Vault
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The five values the Caméras tab needs: where the bridge is (through the Cloudflare tunnel), the two
 * Cloudflare Access service-token headers, and the bridge's own login. Camera credentials never
 * reach the phone: the bridge holds them. Stored encrypted (Keystore), apart from the Somfy login.
 */
data class BridgeConfig(
    val baseUrl: String = "",
    val cfClientId: String = "",
    val cfClientSecret: String = "",
    val user: String = "",
    val password: String = "",
) {
    val isConfigured: Boolean
        get() = root.startsWith("https://") && cfClientId.isNotBlank() && cfClientSecret.isNotBlank() && user.isNotBlank() && password.isNotBlank()

    /** [baseUrl] cleaned up (see [normalizeUrl]), so a bridge-relative path ("/api/...") can be appended. */
    val root: String get() = normalizeUrl(baseUrl)

    /** What is missing, in words, or null when everything is filled in. */
    val missing: String?
        get() = when {
            baseUrl.isBlank() -> "Renseigne l'adresse du bridge"
            root.isEmpty() -> "Adresse du bridge invalide"
            !root.startsWith("https://") -> "L'adresse du bridge doit être en https://"
            cfClientId.isBlank() || cfClientSecret.isBlank() -> "Renseigne les deux en-têtes Cloudflare"
            user.isBlank() || password.isBlank() -> "Renseigne l'utilisateur et le mot de passe du bridge"
            else -> null
        }
}

/**
 * Typed or pasted addresses carry surprises: spaces, invisible characters from a copy, no scheme, a trailing
 * slash, capitals in the host. Returns "https://host[:port][/path]" without trailing slash, or "" when unusable.
 */
fun normalizeUrl(raw: String): String {
    var s = raw.filterNot { it.isWhitespace() || it in INVISIBLE }
    if (s.isEmpty()) return ""
    if (!s.contains("://")) s = "https://$s"
    val url = s.toHttpUrlOrNull() ?: return ""
    return url.toString().trimEnd('/')
}

private const val INVISIBLE = "\u200B\u200C\u200D\u2060\uFEFF\u00A0"

class BridgeConfigStore(private val vault: Vault) {
    fun load() = BridgeConfig(
        baseUrl = vault[URL].orEmpty().trim(),
        cfClientId = vault[CF_ID].orEmpty().trim(),
        cfClientSecret = vault[CF_SECRET].orEmpty().trim(),
        user = vault[USER].orEmpty().trim(),
        password = vault[PASSWORD].orEmpty(),
    )

    fun save(c: BridgeConfig) = vault.put(
        URL to c.baseUrl.trim(), CF_ID to c.cfClientId.trim(), CF_SECRET to c.cfClientSecret.trim(),
        USER to c.user.trim(), PASSWORD to c.password,
    )

    private companion object {
        const val URL = "url"
        const val CF_ID = "cf_id"
        const val CF_SECRET = "cf_secret"
        const val USER = "user"
        const val PASSWORD = "password"
    }
}

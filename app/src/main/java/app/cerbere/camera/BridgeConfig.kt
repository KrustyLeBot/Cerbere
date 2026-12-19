package app.cerbere.camera

import app.cerbere.security.Vault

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
        get() = baseUrl.startsWith("https://") && cfClientId.isNotBlank() && cfClientSecret.isNotBlank() && user.isNotBlank() && password.isNotBlank()

    /** [baseUrl] without a trailing slash, so a bridge-relative path ("/api/...") can be appended. */
    val root: String get() = baseUrl.trim().trimEnd('/')
}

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

package com.lifecontrol.android.data

/**
 * Where the spike points. `10.0.2.2` is the emulator's alias for the host loopback.
 *
 * Two URLs, not one, and the split is measured rather than assumed: the gateway answers 401 on the
 * realm paths, because it authenticates before it routes, so the token endpoint is not proxied. The
 * token therefore comes from Keycloak on 8181, while the API calls go through the gateway on 9000 —
 * T3's "pointed at the gateway, not at the API directly" is about the API calls, not the token
 * request.
 *
 * Note for whoever edits this file: Kotlin nests block comments, so a glob like `realms` followed by
 * a double asterisk inside a KDoc opens a nested comment and the closing marker only closes that
 * one. That is not a style rule, it is a compiler error waiting to happen.
 */
data class ApiConfig(
    val tokenBaseUrl: String,
    val apiBaseUrl: String,
    val realm: String,
    val clientId: String,
) {
    companion object {
        val DEFAULT = ApiConfig(
            tokenBaseUrl = "http://10.0.2.2:8181/",
            apiBaseUrl = "http://10.0.2.2:9000/",
            realm = "life-control-realm",
            clientId = "life-control-client",
        )
    }
}

package com.lifecontrol.android.auth

import android.util.Base64
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** The five claims `CurrentUserContext` reads for tenancy, all at the root of the token. */
private val COMPANY_CLAIMS = listOf(
    "company_id",
    "company_country_id",
    "company_region_id",
    "company_zone_id",
    "company_store_id",
)

data class TokenFacts(val audience: List<String>, val claims: Map<String, String>) {
    val carriesApiAudience: Boolean get() = audience.contains("life-control-api")

    /** One line per fact, so the device can show what T4 asks to be verified. */
    fun describe(): List<String> = buildList {
        add("aud: ${audience.joinToString(", ").ifBlank { "(absent)" }}")
        COMPANY_CLAIMS.forEach { add("$it: ${claims[it] ?: "(absent)"}") }
        add("gateway audience accepted: $carriesApiAudience")
    }
}

/**
 * Decodes the JWT payload without verifying the signature. That is deliberate and it is not a
 * security decision: the app only reads its own token to show what the server put in it, and nothing
 * here authorises anything. The server is what validates the signature.
 */
object Jwt {
    fun payload(token: String): JsonObject? {
        val parts = token.split('.')
        if (parts.size < 2) return null
        return runCatching {
            val bytes = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            JsonParser.parseString(String(bytes, Charsets.UTF_8)).asJsonObject
        }.getOrNull()
    }

    fun factsOf(token: String): TokenFacts {
        val payload = payload(token) ?: return TokenFacts(emptyList(), emptyMap())
        val audience = when {
            !payload.has("aud") -> emptyList()
            payload.get("aud").isJsonArray -> payload.getAsJsonArray("aud").map { it.asString }
            else -> listOf(payload.get("aud").asString)
        }
        val claims = COMPANY_CLAIMS.mapNotNull { name ->
            val element = payload.get(name) ?: return@mapNotNull null
            val value = if (element.isJsonArray) {
                element.asJsonArray.map { it.asString }.joinToString(",")
            } else {
                element.asString
            }
            name to value
        }.toMap()
        return TokenFacts(audience, claims)
    }
}

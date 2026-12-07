package com.lifecontrol.android.data

import com.lifecontrol.android.auth.Jwt
import com.lifecontrol.android.auth.TokenFacts
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

data class Session(val accessToken: String, val facts: TokenFacts)

/**
 * T3: obtain a token through the password grant and hold it for the HTTP clients. The token lives in
 * memory on purpose — persisting it is not part of the spike and would be a decision of its own.
 */
class LoginRepository(
    private val api: AuthApi,
    private val config: ApiConfig = ApiConfig.DEFAULT,
) {
    suspend fun login(username: String, password: String): Result<Session> = runCatching {
        val response = api.passwordGrant(
            realm = config.realm,
            clientId = config.clientId,
            username = username,
            password = password,
        )
        Session(accessToken = response.accessToken, facts = Jwt.factsOf(response.accessToken))
    }

    companion object {
        fun create(config: ApiConfig = ApiConfig.DEFAULT): LoginRepository {
            val api = Retrofit.Builder()
                .baseUrl(config.tokenBaseUrl)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(AuthApi::class.java)
            return LoginRepository(api, config)
        }
    }
}

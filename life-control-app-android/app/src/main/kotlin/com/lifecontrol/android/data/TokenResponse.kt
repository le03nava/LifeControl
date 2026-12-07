package com.lifecontrol.android.data

import com.google.gson.annotations.SerializedName

data class TokenResponse(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("expires_in") val expiresIn: Long = 0,
    @SerializedName("token_type") val tokenType: String = "Bearer",
)

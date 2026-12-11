package com.lifecontrol.android.data

import retrofit2.http.GET
import retrofit2.http.Header

/**
 * `GET /api/profile`, read for one field: `companyStoreId`.
 *
 * It is a **resolved** value and not the stored preference (`ProfileResponse.java:10`): the server
 * answers it only while a store assignment covering today still exists for the caller, and `null`
 * otherwise. That is why S4 prefers the token's claim and falls back to this read — this one is the
 * server's own statement about which store the caller works in, so it cannot disagree with the
 * assignment set the way a manually written attribute can.
 */
interface ProfileApi {
    @GET("api/profile")
    suspend fun profile(@Header("Authorization") authorization: String): ProfileRow
}

/** The profile fields the store resolution reads. Everything else in the response is not touched. */
data class ProfileRow(
    val companyStoreId: String? = null,
)

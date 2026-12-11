package com.lifecontrol.android.data

import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query

/**
 * The one server endpoint this phase consumes, unchanged (S2):
 * `GET /api/product-variants/search?q=&storeId=` (`ProductVariantSearchController.java:32-39`), which
 * requires `lc-admin` or `lc-sales` and always runs inside one store.
 *
 * The token travels as an explicit parameter rather than in an interceptor: there is one caller, and a
 * header the call site writes cannot be attached to a request the call site did not make.
 */
interface ProductVariantApi {
    @GET("api/product-variants/search")
    suspend fun search(
        @Query("q") query: String,
        @Query("storeId") storeId: String,
        @Query("page") page: Int = 0,
        @Query("size") size: Int = 20,
        @Header("Authorization") authorization: String,
    ): PageEnvelope<VariantRow>
}

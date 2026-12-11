package com.lifecontrol.android.data

import com.lifecontrol.android.cart.PaymentMethodRow
import retrofit2.http.GET
import retrofit2.http.Header

/**
 * `GET api/payment-methods` (`PaymentMethodController.java:23`, `:33-39`), which answers
 * `isAuthenticated()` — no role, no company filter — and returns every row of the global catalog,
 * **retired ones included** (`PaymentMethodService.java:34`, `findAllByOrderByPaymentMethodNameAsc`).
 *
 * That is why "only the methods that can take money today" is not decided here (S8): the endpoint does
 * not answer it, and the rule that does lives in `PaymentMethods.enabled`, which `CartRepository`
 * applies so no screen can offer a withdrawn method by forgetting to.
 *
 * The row is [PaymentMethodRow] and not a second shape: it already declares `id`,
 * `paymentMethodName`, `paymentMethodShortName`, `enabled` and `isCash` from
 * `PaymentMethodResponse.java:6-11`, which is what this read is for.
 */
interface PaymentMethodApi {
    @GET("api/payment-methods")
    suspend fun paymentMethods(@Header("Authorization") authorization: String): List<PaymentMethodRow>
}

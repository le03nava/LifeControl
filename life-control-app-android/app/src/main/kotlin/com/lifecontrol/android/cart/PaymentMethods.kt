package com.lifecontrol.android.cart

/**
 * One row of `GET /api/payment-methods` (`PaymentMethodResponse.java:6-13`). The catalog is global and
 * not tenant-scoped, and every field is nullable because the app keeps honest about what arrived.
 */
data class PaymentMethodRow(
    val id: String? = null,
    val paymentMethodName: String? = null,
    val paymentMethodShortName: String? = null,
    val enabled: Boolean? = null,
    val isCash: Boolean? = null,
)

/**
 * S8. The endpoint answers **retired rows too** — `findAllByOrderByPaymentMethodNameAsc` with no
 * `enabled` filter (`PaymentMethodService.java:34`) — so the app is where "only the methods that can
 * take money today" is decided.
 *
 * A row without an id cannot be sent and a row without a name cannot be read, which makes both of them
 * absent from the list rather than present and unusable.
 */
object PaymentMethods {

    fun enabled(rows: List<PaymentMethodRow>): List<PaymentMethodRow> =
        rows.filter { row ->
            row.enabled == true && !row.id.isNullOrBlank() && !row.paymentMethodName.isNullOrBlank()
        }.sortedBy { it.paymentMethodName }
}

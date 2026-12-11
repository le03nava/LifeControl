package com.lifecontrol.android.data

import com.lifecontrol.android.cart.PlannedPayment
import java.math.BigDecimal
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path

/**
 * The three endpoints of S1 — create, add a line, charge — plus the read-back that S4 needs, unchanged
 * from `SalesOrderController.java` (`@RequestMapping("/api/sales-orders")`, line 41) and gated on
 * `hasAnyRole('lc-admin','lc-sales')` per method (`SalesOrderController.java:141`, `:204`, `:252`).
 *
 * Every request body here states **only** fields the server's own request record declares: the API runs
 * `spring.jackson.deserialization.fail-on-unknown-properties=true`
 * (`life-control-api/src/main/resources/application.properties:69`), so a field that is not part of
 * `SalesOrderRequest`, `SalesOrderItemRequest`, `ChargeSalesOrderRequest` or `SalePaymentRequest` is a
 * `400` about a property the operator never typed.
 *
 * The token travels as an explicit parameter, like `ProductVariantApi`: one caller, and a header the call
 * site writes cannot be attached to a request the call site did not make.
 */
interface SalesOrderApi {

    /** `POST api/sales-orders` → 201 with the new document in `DRAFT` (`SalesOrderController.java:140`). */
    @POST("api/sales-orders")
    suspend fun create(
        @Body body: CreateSalesOrderBody,
        @Header("Authorization") authorization: String,
    ): SalesOrderRow

    /**
     * `POST api/sales-orders/{id}/items` → 201 with the **line**, not the document
     * (`SalesOrderController.java:251`). That is why `CartRepository` reads the document back: the
     * document's money is derived in the database from its lines (S4).
     */
    @POST("api/sales-orders/{id}/items")
    suspend fun addItem(
        @Path("id") orderId: String,
        @Body body: AddSalesOrderItemBody,
        @Header("Authorization") authorization: String,
    ): SalesOrderItemRow

    /**
     * `PATCH api/sales-orders/{id}/charge` → 200 with the charged document
     * (`SalesOrderController.java:203`), whose `payments` are the rows the charge appended.
     */
    @PATCH("api/sales-orders/{id}/charge")
    suspend fun charge(
        @Path("id") orderId: String,
        @Body body: ChargeSalesOrderBody,
        @Header("Authorization") authorization: String,
    ): SalesOrderRow

    /**
     * `GET api/sales-orders/{id}` (`SalesOrderController.java:72`) — the read that makes S4 possible: the
     * document's `subtotal`, `taxTotal`, `roundingAdjustment` and `totalAmount` are derived by the
     * database's own triggers, so they can only be read and never computed on this side.
     */
    @GET("api/sales-orders/{id}")
    suspend fun order(
        @Path("id") orderId: String,
        @Header("Authorization") authorization: String,
    ): SalesOrderRow
}

/**
 * The `POST /api/sales-orders` body, field for field from `SalesOrderRequest.java:17-22`: `customerId`
 * (18), `companyStoreId` (19), `shiftId` (20), `userId` (21), `items` (22).
 *
 * Only the store is sent. `customerId` and `shiftId` are declared here so the omission is a stated
 * default rather than a forgotten field, and Gson leaves a `null` out of the JSON entirely — the literal
 * `null` is a value the request would have to mean, and this phase means "no receiver, no shift".
 * `userId` and `items` are not declared at all: the counter sale is attributed by the token's own user,
 * and S9 wants the document to exist without lines so the first line is the one that creates it.
 */
data class CreateSalesOrderBody(
    val companyStoreId: String,
    val customerId: String? = null,
    val shiftId: String? = null,
)

/**
 * The `POST /api/sales-orders/{id}/items` body, field for field from `SalesOrderItemRequest.java:8-21`:
 * `productVariantId` (10), `quantity` (14), `listPrice` (18), `discountApplied` (20). `id` (9) and
 * `promotionId` (21) are left out on purpose — the server generates the line's id, and this phase states
 * no promotion.
 *
 * The server copies `listPrice` into the row and derives the rest in the database
 * (`SalesOrderService.java`), so the price is the client's statement (S7) and it is a `BigDecimal` at the
 * scale the scan row carried: a `Double` would send `100.0` where the row said `100.0000`.
 */
data class AddSalesOrderItemBody(
    val productVariantId: String,
    val quantity: BigDecimal,
    val listPrice: BigDecimal,
    val discountApplied: BigDecimal = BigDecimal.ZERO,
)

/**
 * The `PATCH /api/sales-orders/{id}/charge` body, from `ChargeSalesOrderRequest.java:26-30` (`payments`)
 * whose items are `SalePaymentRequest.java:42` (`paymentMethodId`) and `:47` (`amount`).
 *
 * [PlannedPayment] is reused as the wire shape rather than copied: it already declares exactly those two
 * fields and nothing else, and `tenderedAmount` / `changeAmount` (`SalePaymentRequest.java:53`) stay
 * absent — a card payment states no tender, and a zero there would report a drawer that was never opened.
 */
data class ChargeSalesOrderBody(
    val payments: List<PlannedPayment>,
)

/**
 * One sales order as `GET api/sales-orders/{id}` answers it, from `SalesOrderResponse.java:53-75`.
 *
 * Only the fields the cart reads are declared: `id` (:54), `orderNumber` (:55), `status` (:64),
 * `currency` (:65), the four money parts `subtotal` (:66), `discountTotal` (:67), `taxTotal` (:68),
 * `roundingAdjustment` (:69), `totalAmount` (:70) and `items` (:74). A field nothing prints is a field
 * nothing keeps honest.
 *
 * Money is `BigDecimal` and nullable: Gson fills an absent property with `null`, and a `0` invented where
 * the server said nothing would be a total the document does not have. `BigDecimal` (never `Double`) is
 * the same rule the planner already holds — the server compares with `compareTo`, and `0.1 + 0.2` in
 * binary floating point is a sum the server refuses.
 *
 * [items] is nullable for the same reason and cannot be trusted to have a default: Gson builds the object
 * without running the constructor, so a declared default is only what *this* code sees and never what an
 * absent field becomes. [lines] is the read that a caller should use.
 */
data class SalesOrderRow(
    val id: String? = null,
    val orderNumber: String? = null,
    val status: String? = null,
    val currency: String? = null,
    val subtotal: BigDecimal? = null,
    val discountTotal: BigDecimal? = null,
    val taxTotal: BigDecimal? = null,
    val roundingAdjustment: BigDecimal? = null,
    val totalAmount: BigDecimal? = null,
    val items: List<SalesOrderItemRow>? = null,
) {
    /**
     * The lines the document holds. The server always answers the field — empty for a document with no
     * lines (`SalesOrderService.java:1627-1630` filters the enabled ones) — so this is only a guarantee
     * about what the caller reads, not about what the server sends.
     */
    fun lines(): List<SalesOrderItemRow> = items.orEmpty()
}

/**
 * One line as the document answers it, from `SalesOrderItemResponse.java:42-64`: `id` (:43),
 * `productVariantId` (:45), `quantity` (:46), `listPrice` (:47), `discountApplied` (:48), `subtotal`
 * (:49), `taxAmount` (:52), `finalPrice` (:53) and `productVariantName` (:56).
 *
 * The money is read, never re-derived: `subtotal` is `V81`'s trigger, `taxAmount` and `finalPrice` are
 * `V90`'s, and this app printing its own multiplication would be a second derivation of the same number.
 */
data class SalesOrderItemRow(
    val id: String? = null,
    val productVariantId: String? = null,
    val quantity: BigDecimal? = null,
    val listPrice: BigDecimal? = null,
    val discountApplied: BigDecimal? = null,
    val subtotal: BigDecimal? = null,
    val taxAmount: BigDecimal? = null,
    val finalPrice: BigDecimal? = null,
    val productVariantName: String? = null,
)

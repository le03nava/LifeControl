package com.lifecontrol.android.data

import com.lifecontrol.android.cart.CartLines
import com.lifecontrol.android.cart.ChargePlan
import com.lifecontrol.android.cart.LineDraft
import com.lifecontrol.android.cart.PaymentMethodRow
import com.lifecontrol.android.cart.PaymentMethods
import com.lifecontrol.android.cart.ServerErrors
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** A failed cart step, carrying a sentence the operator can act on rather than an exception's class name. */
open class CartFailure(message: String) : Exception(message)

/**
 * The line reached the server and the document could not be read back: the write happened, so the failure
 * must not be reported as a line that was not added — a second scan of the same article would put it on
 * the document twice.
 */
private class LineSavedButNotRead(message: String) : CartFailure(message)

/**
 * S1 and S9 as one surface: open a document, put lines on it, charge it.
 *
 * **Why creation is lazy.** A document with no enabled lines adds up to zero and the server refuses to
 * charge it with "there is nothing to pay" (`SalesOrderEmptyChargeException.java:27-31`), so an order
 * created before anything is scanned is a row that cannot be charged and nobody will come back for. The
 * first line is therefore the only path that opens a document ([addFirstLine]); a cart that is still
 * empty has no order id at all, and nothing to leave behind.
 *
 * **Why every success is a read document and never a sum.** `subtotal`, `taxTotal`,
 * `roundingAdjustment` and `totalAmount` are derived by the database's triggers from the lines, and the
 * line endpoint answers the line, not the document (S4). So `addLine` re-reads the document it changed:
 * adding the numbers here would be a second derivation of money that already has one, and the screen
 * would print a total the row disagrees with.
 */
class CartRepository(
    private val orders: SalesOrderApi,
    private val methods: PaymentMethodApi,
) {

    /**
     * S8. The catalog endpoint answers retired rows too, so the enabled filter is applied here as well as
     * on the screen: `PaymentMethods.enabled` is the one rule, and using it at the boundary is what keeps
     * a screen from offering a withdrawn method by forgetting to filter.
     */
    suspend fun paymentMethods(session: Session): Result<List<PaymentMethodRow>> =
        calling("Reading the payment methods") {
            PaymentMethods.enabled(methods.paymentMethods(bearer(session)))
        }

    /**
     * `POST api/sales-orders`: the document, in `DRAFT`, without lines.
     *
     * [addFirstLine] is the caller that S9 wants; this one exists because a document that holds no lines
     * has to be expressible to be re-read or inspected, and the server creates it in one request.
     */
    suspend fun createOrder(session: Session, storeId: String): Result<SalesOrderRow> =
        calling("Opening the sale") {
            orders.create(
                body = CreateSalesOrderBody(companyStoreId = storeId),
                authorization = bearer(session),
            )
        }

    /**
     * S9, the first line: it opens the document and then lands on it, so a cart that has nothing in it
     * never created one.
     *
     * The price and the unit come from `T1`'s `LineDraft.Ready` — a scanned row that could not be a line
     * never reaches this function, which is what keeps a `POST` from being spent on a `400`.
     *
     * If the line is refused **after** the document exists, the failure says so: the empty document stays
     * in the database, it can never be charged, and the operator needs to know that is what happened
     * instead of reading a bare line error and scanning again. The one case that says otherwise is a line
     * that was written and only the read-back failed — see [LineSavedButNotRead].
     */
    suspend fun addFirstLine(
        session: Session,
        storeId: String,
        draft: LineDraft.Ready,
    ): Result<SalesOrderRow> {
        val order = createOrder(session, storeId).getOrElse { return Result.failure(it) }
        val orderId = order.id?.trim().orEmpty()
        if (orderId.isEmpty()) {
            return Result.failure(
                CartFailure(
                    "The server created the sale without an id, so there is nothing to put the line on.",
                ),
            )
        }

        val line = addLine(session, orderId, draft)
        val failure = line.exceptionOrNull()
        if (failure != null) {
            // The line was written; only the read-back failed. The sale holds the line, so claiming it is
            // empty would be false and would invite a second scan.
            if (failure is LineSavedButNotRead) return line
            return Result.failure(
                CartFailure(
                    "${failure.message ?: "The line was not added."} The sale $orderId was created and " +
                        "holds no lines, so it cannot be charged.",
                ),
            )
        }
        return line
    }

    /** S1/S7: the line, then the document it now belongs to — read back, never computed. */
    suspend fun addLine(
        session: Session,
        orderId: String,
        draft: LineDraft.Ready,
    ): Result<SalesOrderRow> = calling("Adding the line to the sale") {
        orders.addItem(
            orderId = orderId,
            body = AddSalesOrderItemBody(
                productVariantId = draft.productVariantId,
                quantity = CartLines.QUANTITY,
                listPrice = draft.listPrice,
                discountApplied = BigDecimal.ZERO,
            ),
            authorization = bearer(session),
        )
        reread(session, orderId)
    }

    /**
     * S1/S6: the charge, as the planner stated it.
     *
     * [ChargePlan.Ready] is the only plan that reaches the wire, so a sum that does not close the
     * document's total never leaves the app (`SalesOrderService.java:695` compares with `compareTo`). An
     * empty payment list is refused here as well: the server answers it with "a charge must state at
     * least one payment" (`ChargeSalesOrderRequest.java:27-29`), and a request the app already knows is
     * invalid is a round trip spent to be told so.
     */
    suspend fun charge(
        session: Session,
        orderId: String,
        plan: ChargePlan.Ready,
    ): Result<SalesOrderRow> {
        if (plan.payments.isEmpty()) {
            return Result.failure(
                CartFailure("A charge states at least one payment, and this one states none."),
            )
        }
        return calling("Charging the sale") {
            orders.charge(
                orderId = orderId,
                body = ChargeSalesOrderBody(payments = plan.payments),
                authorization = bearer(session),
            )
        }
    }

    /**
     * The document after its lines changed. A failure here means the line **was** written — so it says
     * that, because a message that reads like "the line failed" invites a second scan of the same article
     * and a document with the article on it twice.
     */
    private suspend fun reread(session: Session, orderId: String): SalesOrderRow = try {
        orders.order(orderId, bearer(session))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        throw LineSavedButNotRead(
            "The line was saved, but reading the sale back failed: ${describe(failure)} The total on " +
                "screen is the previous one until the sale reads again.",
        )
    }

    /**
     * Every request goes through here so that one failure shape reaches the screen: `HttpException` becomes
     * the server's own sentence (or the status code when it states none) through [ServerErrors], and
     * anything else keeps its message.
     *
     * `CancellationException` is rethrown before any of that: it is how a coroutine is stopped, and
     * answering it with a `Result.failure` would report a cancelled screen as a cart error.
     */
    private suspend fun <T> calling(operation: String, block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: CartFailure) {
        Result.failure(failure)
    } catch (failure: Exception) {
        Result.failure(CartFailure("$operation failed: ${describe(failure)}"))
    }

    private fun describe(failure: Exception): String = when (failure) {
        is HttpException -> ServerErrors.detail(failure.code(), errorBodyOf(failure))
        else -> failure.message ?: "the request failed with no detail"
    }

    /**
     * The server's error body, read once. `errorBody()` is a one-shot stream, so it is read here and
     * nowhere else; a body that cannot be read is `null`, which [ServerErrors] turns into the status code.
     */
    private fun errorBodyOf(failure: HttpException): String? = runCatching {
        failure.response()?.errorBody()?.string()
    }.getOrNull()

    private fun bearer(session: Session) = "Bearer ${session.accessToken}"

    companion object {
        fun create(config: ApiConfig = ApiConfig.DEFAULT): CartRepository {
            val retrofit = Retrofit.Builder()
                .baseUrl(config.apiBaseUrl)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
            return CartRepository(
                orders = retrofit.create(SalesOrderApi::class.java),
                methods = retrofit.create(PaymentMethodApi::class.java),
            )
        }
    }
}

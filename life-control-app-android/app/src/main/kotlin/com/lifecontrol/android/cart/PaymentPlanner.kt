package com.lifecontrol.android.cart

import java.math.BigDecimal

/** One payment the operator entered: a method from the catalog and the amount it covers. */
data class PaymentEntry(
    val paymentMethodId: String,
    val methodName: String,
    val amount: BigDecimal,
)

/** One payment as the charge request states it, which is the only two fields the server accepts. */
data class PlannedPayment(
    val paymentMethodId: String,
    val amount: BigDecimal,
)

/** What the screen may do with the payments it has: send them, or say why it cannot. */
sealed interface ChargePlan {
    /** S6: the payments add up to the document's total exactly, and this is what goes on the wire. */
    data class Ready(val payments: List<PlannedPayment>) : ChargePlan

    /** S6: the payments do not add up to the total; [difference] is what is missing (or what is over). */
    data class NotClosing(
        val total: BigDecimal,
        val entered: BigDecimal,
        val difference: BigDecimal,
    ) : ChargePlan {
        /**
         * The message the screen shows instead of the button's effect. It names both numbers, because
         * the server's rejection names them too (`SalesOrderPaymentTotalMismatchException.java:31-36`).
         */
        fun detail(): String {
            val direction = if (difference.signum() > 0) {
                "${difference.toPlainString()} is still missing"
            } else {
                "${difference.negate().toPlainString()} is over the total"
            }
            return "The payments add up to ${entered.toPlainString()} and the document's total is " +
                "${total.toPlainString()}: $direction. A charge's payments add up to the document's " +
                "total exactly."
        }
    }

    /** The document has not reported a total yet, so there is nothing to close against. */
    data class NoTotal(val detail: String) : ChargePlan

    /** The document costs nothing, and the server refuses to charge it at all. */
    data object NothingToPay : ChargePlan

    /** A payment the server would reject on its own (blank method, non-positive amount). */
    data class NotSendable(val detail: String) : ChargePlan
}

/**
 * S6. The charge is planned against the `totalAmount` the **server** reported, and it is planned
 * exactly: `compareTo == 0` is the server's test (`SalesOrderService.java:704`), so the same amount at
 * another scale closes the document and a difference of one unit in the fourth decimal does not.
 *
 * The arithmetic is `BigDecimal` on the strings that came off the wire. A `Double` sum of `0.1` and
 * `0.2` is `0.30000000000000004`, which would refuse a charge the server accepts — the defect this
 * class exists to make impossible rather than unlikely.
 */
object PaymentPlanner {

    fun plan(total: BigDecimal?, entries: List<PaymentEntry>): ChargePlan {
        if (total == null) {
            return ChargePlan.NoTotal(
                "The document does not report a total yet, so there is nothing to charge against it.",
            )
        }
        if (total.signum() <= 0) return ChargePlan.NothingToPay

        entries.firstOrNull { it.paymentMethodId.isBlank() }?.let {
            return ChargePlan.NotSendable("A payment has no method, so the server cannot record how it was paid.")
        }
        entries.firstOrNull { it.amount.signum() <= 0 }?.let {
            return ChargePlan.NotSendable(
                "The payment for ${it.methodName} is ${it.amount.toPlainString()}, and a payment's " +
                    "amount has to be positive.",
            )
        }

        val entered = entries.fold(BigDecimal.ZERO) { sum, entry -> sum + entry.amount }
        if (entered.compareTo(total) != 0) {
            return ChargePlan.NotClosing(total = total, entered = entered, difference = total - entered)
        }
        return ChargePlan.Ready(entries.map { PlannedPayment(it.paymentMethodId, it.amount) })
    }
}

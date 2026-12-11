package com.lifecontrol.android.cart

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S6: the charge's payments have to add up to the document's `totalAmount` **exactly**, and the app
 * computes that against the total the server reported — never against a sum of its own.
 *
 * The server compares with `compareTo(totalAmount) == 0` (`SalesOrderService.java:704`), so two amounts
 * that are equal but carry a different scale are the same amount: `180.0000` from the column and `180`
 * from an entry both close the document. What is *not* allowed is a difference of any size, and the
 * arithmetic that decides it is decimal — a `Double` sum of `0.1` and `0.2` is `0.30000000000000004`,
 * which would refuse a charge the server accepts.
 */
class PaymentPlannerTest {

    private fun entry(id: String, amount: String, name: String = "Cash") =
        PaymentEntry(paymentMethodId = id, methodName = name, amount = BigDecimal(amount))

    private val cash = "0b2a1e55-1d63-4f17-9d0a-2f3f1f5d1a01"
    private val card = "0b2a1e55-1d63-4f17-9d0a-2f3f1f5d1a02"

    @Test
    fun `one payment for the whole total closes the document`() {
        val plan = PaymentPlanner.plan(BigDecimal("180.0000"), listOf(entry(cash, "180.0000")))

        val ready = plan as ChargePlan.Ready
        assertEquals(1, ready.payments.size)
        assertEquals(cash, ready.payments.single().paymentMethodId)
        assertEquals(0, ready.payments.single().amount.compareTo(BigDecimal("180.0000")))
    }

    @Test
    fun `a split that adds up to the total closes the document, in the order the operator entered it`() {
        val plan = PaymentPlanner.plan(
            BigDecimal("180.0000"),
            listOf(entry(cash, "80.0000"), entry(card, "100.0000", name = "Card")),
        )

        val ready = plan as ChargePlan.Ready
        assertEquals(listOf(cash, card), ready.payments.map { it.paymentMethodId })
        assertEquals(0, ready.payments.map { it.amount }.reduce { a, b -> a + b }.compareTo(BigDecimal("180")))
    }

    @Test
    fun `a sum below the total does not close it, and the difference is what is missing`() {
        val plan = PaymentPlanner.plan(BigDecimal("180.0000"), listOf(entry(cash, "100.0000")))

        val gap = plan as ChargePlan.NotClosing
        assertEquals(0, gap.total.compareTo(BigDecimal("180.0000")))
        assertEquals(0, gap.entered.compareTo(BigDecimal("100.0000")))
        assertEquals(0, gap.difference.compareTo(BigDecimal("80.0000")))
        assertTrue(gap.detail(), gap.detail().contains("80.0000"))
        assertTrue(gap.detail(), gap.detail().contains("180.0000"))
    }

    @Test
    fun `a sum above the total does not close it either`() {
        val plan = PaymentPlanner.plan(BigDecimal("180.0000"), listOf(entry(cash, "200.0000")))

        val gap = plan as ChargePlan.NotClosing
        assertEquals(0, gap.difference.compareTo(BigDecimal("-20.0000")))
        assertTrue(gap.detail(), gap.detail().contains("20.0000"))
    }

    @Test
    fun `the same amount at another scale is the same amount`() {
        val plan = PaymentPlanner.plan(BigDecimal("180.0000"), listOf(entry(cash, "180")))

        assertTrue(plan is ChargePlan.Ready)
    }

    @Test
    fun `decimal arithmetic decides, not floating point`() {
        val plan = PaymentPlanner.plan(
            BigDecimal("0.3"),
            listOf(entry(cash, "0.1"), entry(card, "0.2", name = "Card")),
        )

        assertTrue("a Double sum of 0.1 and 0.2 is 0.30000000000000004", plan is ChargePlan.Ready)
    }

    @Test
    fun `no payment at all does not close a document with a total`() {
        val plan = PaymentPlanner.plan(BigDecimal("180.0000"), emptyList())

        val gap = plan as ChargePlan.NotClosing
        assertEquals(0, gap.difference.compareTo(BigDecimal("180.0000")))
    }

    @Test
    fun `a document with no total yet is not chargeable`() {
        val plan = PaymentPlanner.plan(null, listOf(entry(cash, "180")))

        assertTrue(plan is ChargePlan.NoTotal)
        assertTrue((plan as ChargePlan.NoTotal).detail.contains("total"))
    }

    @Test
    fun `a document that costs nothing is not chargeable`() {
        val plan = PaymentPlanner.plan(BigDecimal.ZERO, emptyList())

        assertTrue(plan is ChargePlan.NothingToPay)
    }

    @Test
    fun `a payment the server would reject is refused before it is sent`() {
        assertTrue(PaymentPlanner.plan(BigDecimal("180"), listOf(entry(cash, "0"))) is ChargePlan.NotSendable)
        assertTrue(PaymentPlanner.plan(BigDecimal("180"), listOf(entry(cash, "-5"))) is ChargePlan.NotSendable)
        assertTrue(PaymentPlanner.plan(BigDecimal("180"), listOf(entry("", "180"))) is ChargePlan.NotSendable)
    }

    @Test
    fun `the amount that leaves is the amount the operator entered`() {
        val plan = PaymentPlanner.plan(BigDecimal("180.0000"), listOf(entry(cash, "180.0000")))

        val amount = (plan as ChargePlan.Ready).payments.single().amount
        assertEquals("180.0000", amount.toPlainString())
    }
}

package com.lifecontrol.android.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S8: `GET /api/payment-methods` is a global catalog that answers **disabled rows too** —
 * `findAllByOrderByPaymentMethodNameAsc` with no `enabled` filter (`PaymentMethodService.java:34`),
 * and it is not tenant-scoped at all. So the cart filters, because the server will not.
 */
class PaymentMethodsTest {

    private fun method(id: String, name: String?, enabled: Boolean?, cash: Boolean? = false) =
        PaymentMethodRow(id = id, paymentMethodName = name, enabled = enabled, isCash = cash)

    @Test
    fun `a retired method is not offered`() {
        val offered = PaymentMethods.enabled(
            listOf(
                method("1", "Cash", enabled = true, cash = true),
                method("2", "Retired card", enabled = false),
            ),
        )

        assertEquals(listOf("Cash"), offered.map { it.paymentMethodName })
    }

    @Test
    fun `a method whose flag the server did not send is not offered either`() {
        val offered = PaymentMethods.enabled(listOf(method("1", "Unknown", enabled = null)))

        assertTrue(offered.isEmpty())
    }

    @Test
    fun `the list is read in the order the operator can scan it`() {
        val offered = PaymentMethods.enabled(
            listOf(
                method("1", "Transfer", enabled = true),
                method("2", "Cash", enabled = true, cash = true),
                method("3", "Card", enabled = true),
            ),
        )

        assertEquals(listOf("Card", "Cash", "Transfer"), offered.map { it.paymentMethodName })
    }

    @Test
    fun `the cash flag survives the filter, because the tender rule depends on it`() {
        val offered = PaymentMethods.enabled(
            listOf(
                method("1", "Cash", enabled = true, cash = true),
                method("2", "Card", enabled = true, cash = false),
            ),
        )

        assertEquals(2, offered.size)
        assertEquals(true, offered.single { it.paymentMethodName == "Cash" }.isCash)
        assertEquals(false, offered.single { it.paymentMethodName == "Card" }.isCash)
    }

    @Test
    fun `a row without an id or a name is not a method the operator can pick`() {
        val offered = PaymentMethods.enabled(
            listOf(method("", "Cash", enabled = true), method("2", null, enabled = true)),
        )

        assertTrue(offered.isEmpty())
    }
}

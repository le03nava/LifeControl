package com.lifecontrol.android.cart

import com.lifecontrol.android.data.VariantRow
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S7: the line's price is the one the server returned with the row, not one the app computes.
 *
 * `SalesOrderItemRequest` requires `listPrice` (`SalesOrderItemRequest.java:9-25`) and the server
 * **copies** that value into the row before deriving `subtotal`, tax and `final_price` in the database
 * (`SalesOrderService.java:819-840`). So the string on screen — `100.0000` — is what goes back, and a
 * row that cannot produce a positive price is refused with a message instead of being sent as `0`:
 * `@DecimalMin("0.01")` would answer a 400 the operator cannot read.
 */
class CartLinesTest {

    private fun row(
        id: String? = "2a1f0f43-13b8-4a53-9a5d-0f9a1f6c0001",
        name: String? = "Martillo",
        variant: String? = "Martillo",
        price: String? = "100.0000",
    ) = VariantRow(
        id = id,
        barCode = "1212323323",
        variantName = variant,
        productName = name,
        sku = "23243434",
        listPrice = price,
        stock = "96.0000",
        listed = true,
    )

    @Test
    fun `the scanned row becomes a line with the price the server sent, at its own scale`() {
        val draft = CartLines.draft(row()) as LineDraft.Ready

        assertEquals("2a1f0f43-13b8-4a53-9a5d-0f9a1f6c0001", draft.productVariantId)
        assertEquals("100.0000", draft.listPrice.toPlainString())
        assertEquals("Martillo · Martillo", draft.label)
    }

    @Test
    fun `a row with no price cannot become a line and says which article it was`() {
        val refused = CartLines.draft(row(price = null)) as LineDraft.Refused

        assertTrue(refused.detail, refused.detail.contains("Martillo · Martillo"))
        assertTrue(refused.detail, refused.detail.contains("price"))
    }

    @Test
    fun `a price that is not a number is refused instead of being sent`() {
        assertTrue(CartLines.draft(row(price = "")) is LineDraft.Refused)
        assertTrue(CartLines.draft(row(price = "not a price")) is LineDraft.Refused)
    }

    @Test
    fun `a price the server would reject as non-positive is refused here`() {
        assertTrue(CartLines.draft(row(price = "0.0000")) is LineDraft.Refused)
        assertTrue(CartLines.draft(row(price = "-1.0000")) is LineDraft.Refused)
    }

    @Test
    fun `a row without an id cannot be addressed by the item endpoint`() {
        assertTrue(CartLines.draft(row(id = null)) is LineDraft.Refused)
        assertTrue(CartLines.draft(row(id = "  ")) is LineDraft.Refused)
    }

    @Test
    fun `the quantity a single scan carries is the smallest one the server accepts`() {
        assertEquals(0, CartLines.QUANTITY.compareTo(BigDecimal("1")))
    }
}

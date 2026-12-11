package com.lifecontrol.android.cart

import com.lifecontrol.android.data.VariantRow
import java.math.BigDecimal

/** What a scanned row becomes on the document: a line, or the reason it cannot be one. */
sealed interface LineDraft {
    data class Ready(
        val productVariantId: String,
        val listPrice: BigDecimal,
        val label: String,
    ) : LineDraft

    data class Refused(val detail: String) : LineDraft
}

/**
 * S7. The line's price is the one the scan row carried, parsed exactly and sent back at its own scale.
 *
 * The server requires `listPrice` on the request (`SalesOrderItemRequest.java:9-25`) and copies it into
 * the row before deriving the money in the database (`SalesOrderService.java:819-840`). So the app is
 * the one that states the price — which makes a row without one a refusal here, not a `0` that the
 * server answers with a 400 about a field the operator never saw.
 *
 * A single scan carries one unit. Quantity editing is not part of this phase: scanning the same
 * article twice puts two lines on the document, which is what the operator would be doing anyway.
 */
object CartLines {

    /** The quantity a scan sends; `@DecimalMin("0.01", "quantity must be greater than 0")` is the floor. */
    val QUANTITY: BigDecimal = BigDecimal.ONE

    fun draft(row: VariantRow): LineDraft {
        val label = row.label().ifBlank { "(unnamed variant)" }
        val variantId = row.id?.trim().orEmpty()
        if (variantId.isEmpty()) {
            return LineDraft.Refused(
                "The server returned $label without a variant id, so the sale cannot name it.",
            )
        }
        val price = readPrice(row.listPrice)
            ?: return LineDraft.Refused(
                "The server returned no readable price for $label, so there is nothing to put on the " +
                    "sale line.",
            )
        if (price.signum() <= 0) {
            return LineDraft.Refused(
                "The price of $label is ${price.toPlainString()}, and a sale line's price has to be " +
                    "positive.",
            )
        }
        return LineDraft.Ready(productVariantId = variantId, listPrice = price, label = label)
    }

    /**
     * The price is a string on the row and a `BigDecimal` on the wire. Parsing it here keeps the
     * server's scale: `100.0000` goes back as `100.0000`, not as `100.0` — the document's own money is
     * compared with `compareTo`, so the scale does not decide the amount, but echoing what arrived is
     * what makes the two readings of the same number checkable.
     */
    private fun readPrice(raw: String?): BigDecimal? =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { BigDecimal(it) }.getOrNull() }
}

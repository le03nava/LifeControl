package com.lifecontrol.android.data

/**
 * One row of `GET /api/product-variants/search`, which is `ProductVariantSearchResponse` on the
 * server. Only the fields the scanner reads are declared: the response carries more (prices and cost
 * for other screens, timestamps), and a field nothing renders is a field nothing keeps honest.
 *
 * [barCode] is nullable because the column is: a variant can exist without a barcode, and such a row
 * can never be the answer to a scan — the rule that decides it is in `BarcodeResolution`.
 */
data class VariantRow(
    val id: String?,
    val barCode: String?,
    val variantName: String?,
    val productName: String?,
    val sku: String?,
    val listPrice: String?,
    val stock: String?,
    val listed: Boolean?,
) {
    /** What the operator reads on a candidate row: the product, then the variant. */
    fun label(): String = listOfNotNull(productName, variantName).filter { it.isNotBlank() }.joinToString(" · ")
}

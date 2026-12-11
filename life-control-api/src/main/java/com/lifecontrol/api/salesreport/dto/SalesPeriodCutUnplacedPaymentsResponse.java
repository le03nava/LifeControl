package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;

/**
 * The payments of the range whose order is not {@code COMPLETED}, summed per currency.
 *
 * <p><b>Surfaced and never folded.</b> A cancelled order that already recorded money is a fact an operator has
 * to see, and the payment table is append-only, so nothing else in the tree can correct it: dropping it would
 * leave a drawer that cannot be reconciled and adding it to the totals would report money the period did not
 * complete ({@code S7}). It therefore sits outside every bucket, per currency, and is never added to a total.</p>
 *
 * <p>A voided payment is not money at all and is excluded here for the same reason it is excluded from a
 * bucket: the tree's rule is that a payment is void if and only if a {@code sale_payment_void} row names it
 * ({@code S6}).</p>
 */
public record SalesPeriodCutUnplacedPaymentsResponse(String currency, long paymentCount, BigDecimal amount) {}

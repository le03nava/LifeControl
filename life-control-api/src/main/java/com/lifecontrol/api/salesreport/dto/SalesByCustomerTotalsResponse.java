package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;

/**
 * The money of one currency over the whole range, computed by its own statement grouping by currency alone
 * ({@code S7} of {@code odd/tasks/sales-report-by-customer.md}).
 *
 * <p><b>Not a fold of the buckets or of the counter-sale list.</b> Folding them would turn any bucket-level
 * defect into the total silently; the separate {@code GROUP BY (currency)} makes a disagreement visible, which
 * is the only way a reader can verify the report against itself. Every currency gets its own row and none is
 * derived from another: there is no exchange rate, so MXN and USD are two answers to two questions
 * ({@code S1}).</p>
 *
 * <p>{@code deletedOrderCount} counts the logically deleted completed orders of the currency, and
 * {@code averageTicket} is {@code totalAmount / orderCount} at the schema's scale, {@code null} on zero
 * orders.</p>
 */
public record SalesByCustomerTotalsResponse(
        String currency, long orderCount, long deletedOrderCount, BigDecimal totalAmount, BigDecimal averageTicket) {}

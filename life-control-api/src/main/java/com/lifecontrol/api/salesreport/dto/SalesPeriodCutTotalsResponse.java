package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;

/**
 * The money of one currency over the whole range, computed by its own statement grouping by currency alone.
 *
 * <p><b>Not a fold of the buckets.</b> Folding them would turn any bucket-level defect into the total silently;
 * a separate {@code GROUP BY (currency)} makes a disagreement between the two visible, which is the only way a
 * reader can verify the report against itself ({@code S2}).</p>
 *
 * <p>Every currency gets its own row and none is derived from another: this ecosystem has no exchange rate, so
 * MXN and USD are two answers to two questions.</p>
 */
public record SalesPeriodCutTotalsResponse(
        String currency,
        long orderCount,
        long deletedOrderCount,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal taxTotal,
        BigDecimal roundingAdjustment,
        BigDecimal totalAmount,
        BigDecimal averageTicket) {}

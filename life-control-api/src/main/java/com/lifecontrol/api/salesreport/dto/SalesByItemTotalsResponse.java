package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;

/**
 * One total per currency over the same lines the buckets group, from its own statement ({@code S3}, {@code S7} of
 * {@code odd/tasks/sales-report-by-item.md}).
 *
 * <p><b>Never a fold of the buckets.</b> It comes from a statement grouping by currency alone, so a bucket-level
 * defect shows up as a disagreement between the two instead of silently becoming the total — the shape
 * {@code SalesPeriodCutTotalsResponse} and {@code AccountingReportService} already use. The predicates are
 * deliberately the same as the buckets', so they agree today and the agreement is checkable.</p>
 *
 * <p><b>This is the row a reader reconciles against the period cut.</b> At the grain both reports share —
 * {@code (currency, store)} — the buckets' money plus their cancelled figures plus the documents'
 * {@code roundingAdjustment} should land on the period cut's totals for the same range ({@code S7}). The
 * integration test pins that identity; where it cannot hold, because a document's breakdown predates {@code V80},
 * the remainder is a named figure and not an assumption.</p>
 *
 * <p>{@code costAmount}, {@code unitCost}, {@code marginAmount} and {@code marginRate} are {@code null} when the
 * currency has no costed quantity, for the reason the bucket states: an unknown cost is a {@code null} and a
 * count, never a zero.</p>
 */
public record SalesByItemTotalsResponse(
        String currency,
        long orderCount,
        long lineCount,
        BigDecimal quantity,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal taxTotal,
        BigDecimal totalAmount,
        BigDecimal costedQuantity,
        BigDecimal uncostedQuantity,
        BigDecimal costAmount,
        BigDecimal unitCost,
        BigDecimal marginAmount,
        BigDecimal marginRate,
        SalesByItemCancelledLinesResponse cancelledLines) {}

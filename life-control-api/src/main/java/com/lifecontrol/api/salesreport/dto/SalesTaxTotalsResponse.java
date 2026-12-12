package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;

/**
 * One total per currency over the same lines the tax buckets group, from its own statement ({@code S1} of
 * {@code odd/tasks/sales-report-tax-discount.md}).
 *
 * <p><b>Never a fold of the buckets.</b> It comes from a statement grouping by currency alone, so a bucket-level
 * defect shows up as a disagreement between the two instead of silently becoming the total — the shape
 * {@code SalesByItemTotalsResponse}, {@code SalesPeriodCutTotalsResponse} and {@code AccountingReportService}
 * already use. The predicates are deliberately the same as the buckets', so the two agree today and the agreement
 * is checkable.</p>
 *
 * <p><b>{@code orderCount} counts documents, not lines, and it is the number a reader reconciles the money
 * against</b>: one order can carry several tax codes, so it appears in several buckets while counting once here.
 * A bucket's {@code lineCount} sums to this total's {@code lineCount}; an order count cannot, and that asymmetry is
 * what makes the two statements mutually checkable.</p>
 *
 * <p><b>No currency is ever added to another.</b> There is no exchange rate in this ecosystem, so an amount over
 * two currencies is an amount of nothing; each currency is totalled apart even when the range covers more than
 * one.</p>
 */
public record SalesTaxTotalsResponse(
        String currency,
        long orderCount,
        long lineCount,
        BigDecimal base,
        BigDecimal taxAmount,
        BigDecimal totalAmount,
        BigDecimal discountTotal,
        BigDecimal promotionDiscountTotal,
        BigDecimal unexplainedDiscountTotal,
        SalesTaxCancelledLinesResponse cancelledLines) {}

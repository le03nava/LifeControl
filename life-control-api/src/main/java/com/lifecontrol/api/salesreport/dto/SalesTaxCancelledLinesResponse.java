package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;

/**
 * The lines of one tax bucket that were cancelled: what they would have been charged, stated apart from what sold
 * ({@code S1}, {@code S2} of {@code odd/tasks/sales-report-tax-discount.md}).
 *
 * <p><b>Why this exists at all, in this report more than in any other.</b> Cancelling a line writes its
 * {@code status} and nothing else ({@code SalesOrderService.java:1365}), so the line keeps {@code enabled = true},
 * keeps its derived {@code tax_amount} and stays inside its document's {@code tax_total}. A report that groups
 * lines under a {@code status} predicate therefore tells the truth about what sold and lands <b>below</b> the
 * document for any order with a cancelled line — and this report's whole subject is whether what was charged
 * agrees with what was declared. The difference is printed here instead of being dropped, so the reader can add it
 * back and reconcile instead of discovering a remainder they cannot explain.</p>
 *
 * <p><b>The four figures are the cancelled lines' own stored money</b> — the count of lines, and the sums of
 * {@code subtotal - discount_applied}, {@code discount_applied}, {@code tax_amount} and {@code final_price},
 * exactly as the schema derived and holds them. Never a recomputation and never a negation: they are money that
 * was quoted and not charged, so they are positive and in the bucket's own currency.</p>
 *
 * <p><b>{@code discountTotal} is what makes the discount reconcilable</b> ({@code S2}). The sold discount plus
 * the cancelled one is what the document's own {@code discount_total} holds, because a cancellation writes only
 * {@code status} and never restates the parts above it. Without this figure a store with a cancelled discounted
 * line would report a discount below its document's and leave a remainder no reader could explain; with it, the
 * two add back to the document exactly as the tax pair does.</p>
 */
public record SalesTaxCancelledLinesResponse(
        long lineCount, BigDecimal base, BigDecimal discountTotal, BigDecimal taxAmount, BigDecimal totalAmount) {}

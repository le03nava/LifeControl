package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;

/**
 * The lines of one bucket that were cancelled: what they would have been worth, stated apart from what sold
 * ({@code S4} of {@code odd/tasks/sales-report-by-item.md}).
 *
 * <p><b>Why this exists at all.</b> `sales_order_items.status = 'CANCELLED'` does not move the line's money and
 * does not recompute the document: {@code SalesOrderService.moveItem} writes the status and nothing else, and the
 * document's parts come from {@code enabled = true} lines with no {@code status} predicate
 * ({@code SalesOrderItemRepository.java:44}). Summing lines under {@code enabled} alone therefore reproduces the
 * document's total, and summing them under a {@code status} predicate tells the truth about what sold but lands
 * below it. This report takes the second road and prints the difference here, so the gap between "what the store
 * took" (the period cut) and "what actually sold" (this report) is a number a reader can see, add and reconcile,
 * instead of an unexplained remainder.</p>
 *
 * <p><b>The four figures are the cancelled lines' own stored money</b> — {@code count} of lines and the sums of
 * {@code subtotal}, {@code tax_amount} and {@code final_price} — never a recomputation and never a negation. They
 * are money that was quoted and not charged, so they are stated as they were written, positive, and in the
 * bucket's own currency.</p>
 */
public record SalesByItemCancelledLinesResponse(
        long count, BigDecimal subtotal, BigDecimal taxTotal, BigDecimal totalAmount) {}

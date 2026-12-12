package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What actually sold in one store, in one currency, of one variant, inside the range — with the money the ledger
 * froze for it and the lines that were cancelled beside it ({@code S1}, {@code S4} of
 * {@code odd/tasks/sales-report-by-item.md}).
 *
 * <p><b>The bucket is {@code (currency, store, variant)} and every part of that is identity.</b> The currency is
 * frozen on the document ({@code V80}), so one store can hold MXN before a rate change and USD after it, and
 * adding the two would be an amount of nothing. The store is left-joined, so a store whose catalog row is odd
 * still reports its money and carries a {@code null} name.</p>
 *
 * <p><b>The parts are the line's own money, read as stored.</b> {@code subtotal}, {@code discountApplied},
 * {@code taxAmount} and {@code totalAmount} come from {@code sales_order_items.subtotal},
 * {@code discount_applied}, {@code tax_amount} and {@code final_price}, each derived and held in the database
 * ({@code V81:96}, {@code V90:59-62}, {@code ck_item_subtotal}, {@code ck_item_tax}, {@code ck_item_total}).
 * Nothing here is recomputed from the catalog, from the order or from a payment.</p>
 *
 * <p><b>{@code cancelledLines} is the half that did not sell, and it is stated instead of hidden</b>
 * ({@code S4}). A cancelled line keeps {@code enabled = true}, keeps its money and stays inside its document's
 * total — cancelling writes only {@code status} — so excluding it from the money above is a decision this report
 * makes deliberately and pays for by naming the difference. A bucket whose only activity was cancelled still
 * appears, with a zero {@code lineCount} and its cancelled figures. No cancelled line contributes anywhere else:
 * not to {@code quantity}, not to the parts, not to the cost.</p>
 *
 * <p><b>{@code productName} and {@code variantName} are the snapshots, never a join to the catalog</b>
 * ({@code S3}). The snapshot is frozen per line and a variant can be renamed between two sales, so the bucket
 * carries the name of its most recent line: the name the last sale of that variant used, which is the only one a
 * reader of the range can act on. It is never the catalog's current name, because that would rewrite history.</p>
 *
 * <p><b>The cost is the ledger's, and a missing one is {@code null} plus a count, never {@code 0}</b>
 * ({@code S3}, {@code S5}). {@code costAmount} is the sum of {@code stock_allocation.quantity * unit_cost} over
 * the allocations this variant's sold lines drained, {@code unitCost} is that sum divided by
 * {@code costedQuantity} — the quantity-weighted mean, because one sale drains several layers — and
 * {@code marginAmount} is {@code subtotal - discountTotal - costAmount}. Tax is not revenue: it is collected on
 * behalf of somebody else, so it is stated beside the total and never enters the margin. When no line of the
 * bucket has an allocation — an order that never completed has none at all — the three figures are
 * {@code null} and {@code uncostedQuantity} says how much quantity was sold without a cost, instead of a zero
 * margin pretending the goods were free.</p>
 */
public record SalesByItemBucketResponse(
        String currency,
        UUID storeId,
        String storeName,
        UUID variantId,
        String productName,
        String variantName,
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

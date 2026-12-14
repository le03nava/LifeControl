package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What the discounts of one store cost in one currency, split between what a promotion explains and what it does
 * not ({@code S2} of {@code odd/tasks/sales-report-tax-discount.md}).
 *
 * <p><b>Why this is its own statement and not a reading of the tax buckets.</b> The tax bucket is keyed by
 * {@code (currency, store, tax_code, tax_rate)}, so folding its discount figures by store would make a bucket-level
 * defect invisible in the answer to "what did promotions cost" — the same reason the family gives every total its
 * own statement. Here the grain is {@code (currency, store)}, which is the grain a promotion is asked about.</p>
 *
 * <p><b>{@code promotion_id} is a snapshot of the line's fact, not a join to a promotions catalog.</b> The column
 * records which promotion a line used; the report does not name the promotion, because a rename or a deletion in
 * that catalog must not restate what the discount cost. {@code promotionLineCount} and {@code otherLineCount} are
 * the number of lines on each side, so a large promotional spend is distinguishable from a single deeply
 * discounted sale.</p>
 *
 * <p><b>{@code discountTotal} is stated beside its two halves on purpose.</b> The halves are each their own SQL
 * figure; their sum equalling the total is an identity the report can print and a reader can check, rather than an
 * assumption the Java side enforces by computing one from the other.</p>
 *
 * <p><b>A cancelled line's discount is out of {@code discountTotal} and stated beside it</b> ({@code S2}), in
 * {@code cancelledDiscountTotal} and {@code cancelledLineCount}. Cancelling writes only {@code status}, so the
 * line keeps its {@code discount_applied} and stays inside its document's {@code discount_total}: a report that
 * dropped it in silence would print a discount below the document's own and leave a remainder nobody could
 * explain. The sold discount plus the cancelled one is what {@code sales_orders.discount_total} holds, which is
 * the same reconciliation the tax side prints for its cancelled money.</p>
 */
public record SalesDiscountBucketResponse(
        String currency,
        UUID storeId,
        String storeName,
        BigDecimal discountTotal,
        BigDecimal promotionDiscountTotal,
        BigDecimal unexplainedDiscountTotal,
        long promotionLineCount,
        long otherLineCount,
        long cancelledLineCount,
        BigDecimal cancelledDiscountTotal) {}

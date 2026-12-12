package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What one company charged as tax, in one store, in one currency, under one code and one rate, inside the range —
 * with the taxable base it was charged on, the discounts that explain it, and the cancelled lines beside it
 * ({@code S1}, {@code S2} of {@code odd/tasks/sales-report-tax-discount.md}).
 *
 * <p><b>The bucket is {@code (currency, store, tax_code, tax_rate)}, and the rate is part of the identity.</b> The
 * code says <i>what</i> was charged and the rate says <i>how much</i>; two lines of the same code under 8% and 16%
 * are two different answers to the question this report asks, and folding them would print a rate nobody applied.
 * {@code taxRate} is the fraction the line froze ({@code NUMERIC(9,6)}, so {@code 0.160000} is sixteen percent),
 * never a percentage and never the catalog's current rate.</p>
 *
 * <p><b>{@code base} is the taxable base and not the line's subtotal.</b> The schema derives
 * {@code tax_amount = round((subtotal - discount_applied) * tax_rate, 4)} ({@code V81:171}, {@code V90:61-62}), so
 * the money the rate was applied to is the subtotal <b>minus</b> the discount. Summing {@code subtotal} alone here
 * would print a base that never existed and would not satisfy {@code tax_amount = base * tax_rate} even where it
 * can. {@code total_amount} is {@code final_price}, which is base plus tax.</p>
 *
 * <p><b>The discount is split into the half a promotion explains and the half it does not</b> ({@code S2}).
 * {@code promotionDiscountTotal} sums {@code discount_applied} over the lines that name a {@code promotion_id};
 * {@code unexplainedDiscountTotal} sums it over the lines that do not. Each half is its own SQL figure, so
 * {@code discountTotal} disagreeing with their sum is a defect the report shows instead of hiding, and "what did
 * promotions actually cost" has an answer that a manual discount cannot inflate.</p>
 *
 * <p><b>The tax is read from the line's frozen snapshot, so a later rate never restates history</b>
 * ({@code ADR-0002} decision 6): {@code tax_code} and {@code tax_rate} are copies taken when the line was written,
 * and {@code tax_amount} was derived from them by the database. Nothing here is recomputed from
 * {@code tax_rate}'s table, whose rows carry the region axis and the authority rule and change over time.</p>
 *
 * <p><b>A rate of zero is a bucket, not an absence.</b> {@code NA}, {@code TASA_0} and {@code EXENTO} are the codes
 * {@code TaxCodeService.ZERO_RATE_CODES} decides at write time, and a bucket that charged nothing while declaring
 * one of them is exactly what a reader needs to see: a report that omitted zero buckets would make "nothing was
 * exempt" and "exempt sales were not grouped" the same sentence.</p>
 */
public record SalesTaxBucketResponse(
        String currency,
        UUID storeId,
        String storeName,
        String taxCode,
        BigDecimal taxRate,
        long lineCount,
        BigDecimal base,
        BigDecimal taxAmount,
        BigDecimal totalAmount,
        BigDecimal discountTotal,
        BigDecimal promotionDiscountTotal,
        BigDecimal unexplainedDiscountTotal,
        SalesTaxCancelledLinesResponse cancelledLines) {}

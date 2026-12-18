package com.lifecontrol.api.fiscal.dto;

import java.math.BigDecimal;

/**
 * One currency's half of the reconciliation between charged tax and stamped fiscal documents ({@code S2},
 * {@code S3} of {@code odd/tasks/fiscal-tax-reconciliation.md}).
 *
 * <p><b>Only {@code STAMPED} documents contribute to {@code stampedCount} and {@code stampedTotal}</b>, and a
 * {@code DRAFT} attempt is never money. A stamped original that a cancellation row names is excluded from the
 * stamped money and counted once in {@code cancelledDocumentCount} — excluded and counted are the same set by
 * construction, so a cancelled invoice never contributes its figures twice.</p>
 *
 * <p><b>{@code stampedTotal} is the sum of {@code tax_transferred}</b> — only the transferred tax, never the
 * withheld half — at the schema's scale of four decimals, {@code 0.0000} when nothing is stamped. A document is
 * <b>matched</b> when {@code |tax_transferred - sale.tax_total|} is at most one minor unit of the document's
 * currency, read from {@code currency.minor_units}: the same tolerance the deferred write-time guard states, so
 * exact equality is deliberately never the comparison.</p>
 *
 * <p><b>{@code neverStampedSalesCount} is a population of its own</b>: the {@code COMPLETED} sales of the range
 * with no {@code STAMPED} document, cancelled or not. A sale with only a {@code DRAFT} attempt belongs here, and a
 * charged sale with no stamped document contributes to no stamped figure.</p>
 */
public record FiscalDocumentReconciliationBucketResponse(
        String currency,
        long stampedCount,
        long matchedCount,
        long mismatchedCount,
        BigDecimal stampedTotal,
        long neverStampedSalesCount,
        long cancelledDocumentCount) {}

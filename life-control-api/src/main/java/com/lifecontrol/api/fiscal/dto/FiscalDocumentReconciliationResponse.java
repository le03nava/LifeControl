package com.lifecontrol.api.fiscal.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * How many fiscal documents of a business-date range are stamped, how much they declare, whether each still
 * matches its sale within the schema's own tolerance, how many charged sales have no stamped document, and how
 * many documents are cancelled and therefore excluded ({@code S1}–{@code S3} of
 * {@code odd/tasks/fiscal-tax-reconciliation.md}).
 *
 * <p><b>One bucket per currency, never one cross-currency figure.</b> There is no exchange rate in this
 * ecosystem, so an amount over two currencies is an amount of nothing; each currency is reported apart even when
 * the range covers more than one. A bucket exists for every currency that appears in any of the three populations
 * — stamped documents, cancellation rows, completed sales with no stamped document.</p>
 *
 * <p><b>{@code from} and {@code to} echo the requested bounds</b>, {@code null} when the caller left them open. An
 * inverted range is a 400 naming both values, and an empty period is a 200 with an empty bucket list, never a 404
 * and never a zero bucket.</p>
 */
public record FiscalDocumentReconciliationResponse(
        UUID companyId, LocalDate from, LocalDate to, List<FiscalDocumentReconciliationBucketResponse> buckets) {}

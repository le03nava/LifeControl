package com.lifecontrol.api.salesreport.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What actually sold in one company over a business-date range, per {@code (currency, store, variant)}
 * ({@code S1}, {@code S3}, {@code S6} of {@code odd/tasks/sales-report-by-item.md}).
 *
 * <p><b>One bucket set and one total per currency, and no currency is ever added to another.</b> There is no
 * exchange rate in this ecosystem, so an amount over two currencies is an amount of nothing; each currency is
 * totalled apart even when the range covers more than one.</p>
 *
 * <p><b>{@code from} and {@code to} echo the requested bounds</b>, {@code null} when the caller left them open.
 * An empty period is a 200 with empty lists, never a 404 and never a zero bucket: a range that sold nothing and a
 * range nobody asked about must not print the same report.</p>
 *
 * <p><b>Only {@code COMPLETED} orders contribute</b>, which is where the money is; the other states are counted
 * by the period cut, not here. A cancelled <i>line</i> of a completed order is the case this report has and the
 * period cut does not, and it is stated per bucket in {@code cancelledLines} instead of being dropped or
 * silently kept.</p>
 */
public record SalesByItemResponse(
        UUID companyId,
        LocalDate from,
        LocalDate to,
        List<SalesByItemBucketResponse> buckets,
        List<SalesByItemTotalsResponse> totals) {}

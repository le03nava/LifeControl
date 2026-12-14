package com.lifecontrol.api.salesreport.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What a company charged as tax and gave away as discount over a business-date range, grouped by the code and rate
 * that produced the charge ({@code S1}, {@code S2} of {@code odd/tasks/sales-report-tax-discount.md}).
 *
 * <p><b>One bucket per {@code (currency, store, tax_code, tax_rate)}, one total per currency, and one discount
 * bucket per {@code (currency, store)}.</b> The three are separate statements over the same predicate, as the two
 * sibling reports do, so a defect in one grain shows as a disagreement instead of becoming the other's figure.</p>
 *
 * <p><b>{@code from} and {@code to} echo the requested bounds</b>, {@code null} when the caller left them open. An
 * empty period is a 200 with empty lists, never a 404 and never a zero bucket: a range that charged nothing and a
 * range nobody asked about must not print the same report.</p>
 *
 * <p><b>Only {@code COMPLETED} orders contribute</b>, which is where the money is. A cancelled <i>line</i> of a
 * completed order keeps its money and its document's total — cancelling writes only {@code status} — so it is
 * excluded from the money and stated per bucket in {@code cancelledLines}, never dropped and never silently
 * kept.</p>
 */
public record SalesTaxDiscountResponse(
        UUID companyId,
        LocalDate from,
        LocalDate to,
        List<SalesTaxBucketResponse> taxBuckets,
        List<SalesTaxTotalsResponse> taxTotals,
        List<SalesDiscountBucketResponse> discounts) {}

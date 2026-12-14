package com.lifecontrol.api.salesreport.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The sales report by customer of one company over a business-date range ({@code S1}, {@code S2} of
 * {@code odd/tasks/sales-report-by-customer.md}).
 *
 * <p><b>Why the counter sale is a list of its own and never a customer bucket.</b>
 * {@code sales_orders.customer_id} is nullable since {@code V105} and the seeded {@code 'Cliente General'} was
 * deleted on purpose: a null is a fact about the sale — nobody to invoice, a counter sale — and not a missing
 * value ({@code S4}). Folding those orders into a customer row would invent the receiver the schema refuses to
 * invent, and the bucket carries no name and no id because there is nobody to name ({@code S5}).</p>
 *
 * <p><b>Why {@code totals} is not a fold of {@code buckets} plus {@code counterSales}.</b> It comes from its own
 * statement grouping by currency alone over every completed order of the range, so a bucket-level defect shows as
 * a disagreement between the two instead of becoming the total ({@code S7}). What the contract does require is
 * that the buckets plus the counter-sale bucket reconcile with those totals at the {@code currency} grain, and
 * with the period cut's totals for the same range.</p>
 *
 * <p><b>Why every currency is its own row.</b> There is no exchange rate in this ecosystem, so an amount over two
 * currencies is an amount of nothing ({@code S1}). {@code from} and {@code to} echo the requested bounds,
 * {@code null} when the caller left them open; an empty range is a 200 with empty lists, never a 404 and never a
 * zero bucket.</p>
 */
public record SalesByCustomerResponse(
        UUID companyId,
        LocalDate from,
        LocalDate to,
        List<SalesByCustomerBucketResponse> buckets,
        List<SalesByCustomerCounterSaleResponse> counterSales,
        List<SalesByCustomerTotalsResponse> totals) {}

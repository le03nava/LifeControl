package com.lifecontrol.api.salesreport.dto;

/**
 * How many documents of the range are in one state that is not {@code COMPLETED}.
 *
 * <p>{@code COMPLETED} is deliberately absent from the list: it is the money, and the buckets already count it.
 * Everything else is a document that has not taken money yet or will not take it, and reporting it beside the
 * totals is what keeps "0 sales" and "5 orders waiting for confirmation" from printing the same report
 * ({@code S4}).</p>
 */
public record SalesPeriodCutStateCountResponse(String status, long count) {}

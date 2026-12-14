package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The completed documents of the range whose {@code shift_id} is null, counted per {@code (currency, store)} —
 * {@code ordersWithoutShift} of {@code S4} in {@code odd/tasks/sales-report-period-cut-by-shift.md}.
 *
 * <p><b>It is a count, never a bucket with a null shift.</b> Reporting a bucket whose shift is {@code null}
 * would print an absence where a value belongs and read as if some shift had taken the money; the documents
 * without a shift are a fact about them — nobody opened a shift for that sale — and they are stated here, beside
 * the buckets and outside every one of them ({@code S4}).</p>
 *
 * <p><b>The money is stated so the range reconciles.</b> {@code totalAmount} is the sum those documents took
 * under the same predicate as the buckets, so a reader adds the shift buckets, this list and the misplaced
 * documents to reach the {@code (currency)} totals, instead of discovering a remainder with no owner.</p>
 */
public record SalesShiftCutUnassignedResponse(
        String currency,
        UUID storeId,
        String storeName,
        long orderCount,
        long deletedOrderCount,
        BigDecimal totalAmount) {}

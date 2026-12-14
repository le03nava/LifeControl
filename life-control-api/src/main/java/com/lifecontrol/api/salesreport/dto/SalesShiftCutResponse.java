package com.lifecontrol.api.salesreport.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The period cut at the shift grain: one bucket per {@code (currency, store, shift)} over the completed orders
 * of a date range, one total per currency from its own statement, the documents with no shift counted beside
 * them, and the documents whose shift belongs to another store named instead of dropped ({@code S1}–{@code S8}
 * of {@code odd/tasks/sales-report-period-cut-by-shift.md}).
 *
 * <p><b>It is a sibling path, not a mode of the store cut.</b> {@code /period-cut} keeps answering exactly what
 * it answered for a caller that does not ask for this dimension: same path, same payload, byte-identical
 * ({@code S6}). The shift grouping is its own statement over the same predicate — never a fold of the store
 * buckets, so a defect in a shift bucket shows as a disagreement with the store bucket instead of becoming it.</p>
 *
 * <p><b>The three lists are disjoint and together they are the range.</b> Every completed order of the range is
 * either inside one shift bucket (its shift belongs to its own store), counted in {@code ordersWithoutShift}
 * (its {@code shift_id} is null) or named in {@code misplacedShiftOrders} (its shift belongs to another store).
 * That is what makes {@code sum(buckets) + sum(ordersWithoutShift) + sum(misplacedShiftOrders) = totals} at the
 * grain both share, {@code (currency)}, an identity the test fixes.</p>
 *
 * <p><b>No currency is ever added to another, and an empty range is a 200 with empty lists</b> ({@code S8}).
 * {@code totals} reuses the cut's own total shape because it is the same statement: its own
 * {@code GROUP BY currency} over every completed order of the range, never a fold of any bucket list.</p>
 */
public record SalesShiftCutResponse(
        UUID companyId,
        LocalDate from,
        LocalDate to,
        List<SalesShiftCutBucketResponse> buckets,
        List<SalesPeriodCutTotalsResponse> totals,
        List<SalesShiftCutUnassignedResponse> ordersWithoutShift,
        List<SalesShiftCutMisplacedOrderResponse> misplacedShiftOrders) {}

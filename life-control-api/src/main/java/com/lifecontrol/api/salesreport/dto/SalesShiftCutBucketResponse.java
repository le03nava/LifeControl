package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The money taken by one shift of one store in one currency inside the range — the period cut at the grain the
 * {@code (currency, store)} bucket cannot see ({@code S1}, {@code S2} of
 * {@code odd/tasks/sales-report-period-cut-by-shift.md}).
 *
 * <p><b>The bucket is {@code (currency, store, shift)} and the shift is identified by its id and its
 * {@code openedAt}.</b> {@code shifts} has no name column; {@code shifts.user_id} names who opened it and is
 * presentation, never part of the key ({@code S3}). The shift is left-joined to the document's own store through
 * {@code shifts.company_store_id}, so a sale whose shift belongs to another store is in no bucket at all and is
 * named in {@link SalesShiftCutResponse#misplacedShiftOrders()} instead of being folded into a bucket it does
 * not belong to ({@code S5}).</p>
 *
 * <p><b>The money columns are the cut's own, read as stored.</b> {@code subtotal}, {@code discountTotal},
 * {@code taxTotal}, {@code roundingAdjustment} and {@code totalAmount} are the sums the {@code (currency, store)}
 * bucket carries for the same documents, so the two grainings reconcile instead of being two definitions of the
 * money ({@code S2}). {@code averageTicket} is {@code totalAmount / orderCount} at the schema's scale.</p>
 *
 * <p><b>{@code orderCount} is completed orders and {@code deletedOrderCount} the ones among them that were
 * logically deleted.</b> A logically deleted order did not un-take its money, so it stays inside the sums and is
 * counted here instead.</p>
 */
public record SalesShiftCutBucketResponse(
        String currency,
        UUID storeId,
        String storeName,
        UUID shiftId,
        LocalDateTime openedAt,
        long orderCount,
        long deletedOrderCount,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal taxTotal,
        BigDecimal roundingAdjustment,
        BigDecimal totalAmount,
        BigDecimal averageTicket) {}

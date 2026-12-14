package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The money one customer left in one currency inside the range, with their lifetime purchase dates and whether
 * they were already a customer before it ({@code S2}, {@code S3}, {@code S8} of
 * {@code odd/tasks/sales-report-by-customer.md}).
 *
 * <p><b>The bucket is {@code (currency, customer)} and the currency is part of its identity.</b>
 * {@code sales_orders.currency} is frozen on the document, so one customer can hold MXN before a rate change and
 * USD after it, and adding the two would be an amount of nothing ({@code S1}).</p>
 *
 * <p><b>Why {@code firstPurchase} and {@code lastPurchase} are lifetime facts and not the range's own dates.</b>
 * They are the min and max {@code COMPLETED} {@code order_date} of that customer across the whole tenant
 * ({@code S8}), so a reader sees a customer who bought before and after the period. Reading the range's own
 * min/max instead would print the same two dates for every bucket that had one order in the period.</p>
 *
 * <p><b>Why {@code returning} is a comparison against the range and not a flag computed inside it.</b> A customer
 * is new when their first purchase falls inside the range and returning when it predates it — measuring inside
 * the range would call every customer new ({@code S3}). The flag is {@code firstPurchase < from}, and it is
 * {@code false} for every bucket when {@code from} is open, because the range then starts at the beginning.</p>
 *
 * <p><b>{@code orderCount} is completed orders and {@code deletedOrderCount} the ones among them that were
 * logically deleted.</b> A deleted order did not un-take its money, so it stays inside the sums and is counted
 * here instead — exactly as the period cut does, so the two reconcile ({@code S7}). {@code averageTicket} is
 * {@code totalAmount / orderCount} at the schema's scale and {@code null} on zero orders.</p>
 *
 * <p><b>The name is joined from {@code customers}, because {@code sales_orders} carries no name snapshot.</b> The
 * composite key {@code V106} states which row it is, and a disabled customer still resolves its name: retiring a
 * customer is not forgetting who bought ({@code S4}).</p>
 */
public record SalesByCustomerBucketResponse(
        String currency,
        UUID customerId,
        String customerName,
        long orderCount,
        long deletedOrderCount,
        BigDecimal totalAmount,
        BigDecimal averageTicket,
        LocalDate firstPurchase,
        LocalDate lastPurchase,
        boolean returning) {}

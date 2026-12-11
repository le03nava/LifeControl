package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The money taken in one store in one currency inside the range, with the payments that took it.
 *
 * <p><b>The bucket is {@code (currency, store)} and the currency is part of its identity.</b>
 * {@code sales_orders.currency} is frozen on the document, so one store can hold MXN before a rate change and
 * USD after it, and adding the two would be an amount of nothing ({@code S2}). The store is left-joined, so a
 * store whose catalog row is odd still reports its money instead of disappearing; {@code storeName} is
 * {@code null} for exactly that reason.</p>
 *
 * <p><b>{@code orderCount} is completed orders and {@code deletedOrderCount} the ones among them that were
 * logically deleted.</b> A deleted order did not un-take its money, so it stays inside the sums and is counted
 * here instead: a drawer report that loses a row without saying so cannot be reconciled ({@code S8}).</p>
 *
 * <p><b>{@code averageTicket} is {@code totalAmount / orderCount} at the schema's scale, and {@code null}
 * when there is no completed order.</b> A zero would read as a real empty ticket ({@code S5}).</p>
 *
 * <p><b>The four parts are stated beside the total because the document is their authority</b>
 * ({@code ck_order_total}), so a reader can see what the sum is made of instead of trusting one number.</p>
 */
public record SalesPeriodCutBucketResponse(
        String currency,
        UUID storeId,
        String storeName,
        long orderCount,
        long deletedOrderCount,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal taxTotal,
        BigDecimal roundingAdjustment,
        BigDecimal totalAmount,
        BigDecimal averageTicket,
        List<SalesPeriodCutPaymentResponse> payments) {}

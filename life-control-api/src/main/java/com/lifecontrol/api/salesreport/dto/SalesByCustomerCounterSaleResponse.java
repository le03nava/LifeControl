package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;

/**
 * The counter sales of one currency: the completed orders of the range that name no receiver ({@code S4} of
 * {@code odd/tasks/sales-report-by-customer.md}).
 *
 * <p><b>No name and no id.</b> {@code sales_orders.customer_id} is nullable since {@code V105} and the seeded
 * {@code 'Cliente General'} was deleted on purpose: a null is a fact about the sale, and a bucket that invented a
 * name for it would restore the fictitious receiver ({@code S5}). It is never folded into a customer row.</p>
 *
 * <p>{@code orderCount} is completed orders, {@code deletedOrderCount} the ones among them logically deleted, and
 * {@code averageTicket} is {@code totalAmount / orderCount} at the schema's scale and {@code null} on zero
 * orders.</p>
 */
public record SalesByCustomerCounterSaleResponse(
        String currency, long orderCount, long deletedOrderCount, BigDecimal totalAmount, BigDecimal averageTicket) {}

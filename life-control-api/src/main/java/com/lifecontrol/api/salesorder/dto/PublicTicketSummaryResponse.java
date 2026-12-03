package com.lifecontrol.api.salesorder.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * One sale's minimal summary, as the printed ticket's public page answers it (S4/S5, {@code T1} of
 * {@code odd/tasks/public-invoicing-page.md}).
 *
 * <p><b>It is deliberately not a {@link SalesOrderResponse}.</b> That record carries the lines and the payments,
 * and this answer reaches whoever holds a ticket's token — a bearer secret with no second factor. What was bought
 * is the receipt's business and the paper already prints it, so the public summary states the document and never
 * its contents: no items, no payments, and no shape that could be extended with either without a decision. The
 * money is answered because a customer stating a receiver is confirming an amount.</p>
 *
 * <p><b>{@code receiverDeclared} is a fact and never an identity.</b> It answers whether the sale already names a
 * receiver — a registered customer is invoiced to that customer and the page has nothing to ask — and it never
 * carries the id, the name or the tax id, because a holder of one ticket must not learn anything about another
 * customer. The value is {@code sale.getCustomerId() != null} at the moment of the read.</p>
 *
 * <p><b>The currency is a read of the row, not a field of the entity.</b> {@link com.lifecontrol.api.salesorder.model.SalesOrder}
 * does not map {@code sales_orders.currency} on purpose: {@code V80}'s trigger derives it from the owning company
 * and is its one writer, so mapping it would make it a field something could set. It is therefore answered from
 * {@code SalesOrderRepository#findCurrencyCode}, the same query the authenticated read uses.</p>
 *
 * <p><b>Every money member is the document's own number</b> (ADR-0002 decision 3): the four parts are derived by
 * the schema and the total is their sum, exactly. The summary never recomputes them client-side and never rounds
 * them a second time.</p>
 *
 * @param orderNumber the sale's printed number — the handle the customer already has on the paper
 * @param orderDate when the sale was placed, which is the document date the fiscal fields are later stated against
 * @param status the sale's typed state as its code (ADR-0004 decision 1). It is always {@code COMPLETED} on a
 *     {@code 200}, because a document that is not a purchase yet answers the same {@code 404} an unresolved token
 *     does; it travels so the page renders the document it received instead of assuming one
 * @param currency the document's own currency code (ADR-0002 decision 2): what its money is denominated in, and
 *     the code a page must print the amounts with rather than a literal
 * @param subtotal Σ of the lines' subtotals, at the four decimals the column carries
 * @param discountTotal Σ of the lines' discounts, at the document's level
 * @param taxTotal Σ of the lines' tax amounts, each derived from the rate its line copied at write time
 * @param roundingAdjustment the single rounding to the currency's {@code minor_units} (ADR-0002 decision 1),
 *     stated so the four parts add up to {@code totalAmount} exactly
 * @param totalAmount what the document is worth, and the sum of the four parts above
 * @param receiverDeclared whether the sale already names a receiver. <b>The fact, never the receiver</b>: a holder
 *     of a token learns whether there is a customer to invoice, not who it is
 */
public record PublicTicketSummaryResponse(
        String orderNumber,
        LocalDateTime orderDate,
        String status,
        String currency,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal taxTotal,
        BigDecimal roundingAdjustment,
        BigDecimal totalAmount,
        boolean receiverDeclared) {}

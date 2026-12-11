package com.lifecontrol.api.salesreport.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One payment group of a bucket: the money one method and one direction took inside a {@code (currency, store)}
 * of the range.
 *
 * <p><b>Why the pair is {@code (methodId, direction)} and not the method alone.</b> A refund returns money
 * instead of taking it, and a drawer report that showed only a net number could not tell a 500 day from a 1500
 * day with 1000 refunded ({@code S6}). The two directions are counted and summed apart so each of them can be
 * reconciled against the drawer.</p>
 *
 * <p><b>{@code tenderedAmount} and {@code changeAmount} are summed as stated, and are {@code null} when no
 * payment of the group had them.</b> Only a cash charge states the pair ({@code ck_payment_tender}: both or
 * neither), so {@code null} means "no cash was counted for this method" and never a zero, which would report a
 * customer who handed over nothing.</p>
 *
 * <p>{@code paymentCount} is the number of rows behind the group, so a single 300 charge and three 100 charges
 * are distinguishable without a second query.</p>
 */
public record SalesPeriodCutPaymentResponse(
        UUID methodId,
        String methodName,
        String direction,
        long paymentCount,
        BigDecimal amount,
        BigDecimal tenderedAmount,
        BigDecimal changeAmount) {}

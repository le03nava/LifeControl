package com.lifecontrol.api.salesreport.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The period cut of one company: one bucket per {@code (currency, store)} and one total per currency, over a
 * business-date range ({@code S1}, {@code S2}, {@code S3}, {@code S5}).
 *
 * <p><b>Why the money is the document's own parts and not a recomputation.</b> {@code sales_orders} states
 * {@code subtotal}, {@code discountTotal}, {@code taxTotal}, {@code roundingAdjustment} and
 * {@code totalAmount}, and {@code ck_order_total} holds the four parts equal to the total. That is one
 * authority; a sum over the lines or over the payments would be a second one that can disagree
 * ({@code S5}, and the recorded limit "the money comes from {@code sales_orders}").</p>
 *
 * <p><b>Why {@code totals} is not a fold of {@code buckets}.</b> It comes from its own statement grouping by
 * currency alone, so a bucket-level defect shows as a disagreement between the two instead of becoming the
 * total — the precedent is {@code AccountingReportService}'s separate count statement. Each currency is
 * totalled apart: there is no exchange rate in this ecosystem, so an amount over two of them is an amount of
 * nothing ({@code S2}).</p>
 *
 * <p><b>Why the state counts and the unplaced payments sit beside the money.</b> Only {@code COMPLETED}
 * contributes money ({@code S4}), so "0 sales" and "5 orders waiting for confirmation" would otherwise print
 * the same report; and a payment whose order is not completed is a fact of its own, surfaced per currency and
 * neither folded into the totals nor dropped ({@code S7}).</p>
 *
 * <p>{@code from} and {@code to} echo the requested bounds, {@code null} when the caller left them open. An
 * empty range is a 200 with empty lists, never a 404 and never a zero bucket ({@code S3}).</p>
 */
public record SalesPeriodCutResponse(
        UUID companyId,
        LocalDate from,
        LocalDate to,
        List<SalesPeriodCutBucketResponse> buckets,
        List<SalesPeriodCutTotalsResponse> totals,
        List<SalesPeriodCutStateCountResponse> ordersNotCompleted,
        List<SalesPeriodCutUnplacedPaymentsResponse> paymentsWithoutCompletedOrder) {}

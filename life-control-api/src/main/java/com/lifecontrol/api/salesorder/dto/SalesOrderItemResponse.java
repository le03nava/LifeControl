package com.lifecontrol.api.salesorder.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One line of a sales order, as the API answers it.
 *
 * @param statusId the catalog row the line's state is labelled by, <b>projected from {@code status}</b>: the
 *     line stores no pointer any more, so the pair is a lookup by code in the line's own family
 * @param statusName the label of that row — presentation, never the line's state
 * @param status the line's typed state as its code (ADR-0004 decision 3) — {@code PENDING}, {@code ADDED} or
 *     {@code CANCELLED} — and the authority the pair is derived from
 * @param subtotal the line's money as {@code V81} derives it: {@code round(list_price * quantity, 4)}, by the
 *     trigger {@code trg_sales_order_items_subtotal}. Read from the row, never re-derived here
 * @param taxCode the catalog code the line copied from its product at write time (decision 6, S1/S2); it
 *     travels even when the rate is {@code 0} — {@code TASA_0} and {@code EXENTO} are two different zeroes —
 *     and it is the snapshot, never a lookup performed while answering this response
 * @param taxRate the rate as it stood at write time — a snapshot, so a later {@code tax_rate} row never
 *     restates a past sale
 * @param taxAmount {@code round((subtotal - discount_applied) * tax_rate, 4)}, derived by
 *     {@code trg_sales_order_items_tax_and_total} and held by {@code ck_item_tax}
 * @param finalPrice the line's total as {@code V90} derives it: {@code subtotal - discount_applied +
 *     tax_amount}. It reports the stored line total and not the unit price the line was built from
 * @param productNameSnapshot the product's name as the catalog gave it when the line was written — by {@code V81}
 *     for the rows that existed when it ran, and by the line writers since — so a ticket reprinted in a year reads
 *     the same whatever the catalog says then (decision 4). Null only on a row written by something other than
 *     this service
 * @param variantNameSnapshot the variant's name, on the same terms as {@link #productNameSnapshot}
 * @param productVariantName the article as the ticket prints it, composed from the three snapshot columns beside
 *     it: the product's short name — or its full name when the catalog states no short name — and, on a
 *     {@code MULTI} product, the variant's name after a {@code U+00B7} MIDDLE DOT between two spaces. Never the
 *     literal {@code "null"}
 * @param productShortNameSnapshot the product's short name as the catalog gave it, {@code null} when the catalog
 *     stated none; it is the half {@link #productVariantName} falls back from, reported so a client can tell a
 *     curated short name from a full one
 * @param variantModeSnapshot the product's variant mode — {@code SIMPLE} or {@code MULTI} — frozen with the
 *     names: it is the authority the composition reads, and deriving it from a variant count would be a different
 *     question, because a {@code MULTI} product with one variant is legal
 */
public record SalesOrderItemResponse(
        UUID id,
        UUID salesOrderId,
        UUID productVariantId,
        BigDecimal quantity,
        BigDecimal listPrice,
        BigDecimal discountApplied,
        BigDecimal subtotal,
        String taxCode,
        BigDecimal taxRate,
        BigDecimal taxAmount,
        BigDecimal finalPrice,
        String productNameSnapshot,
        String variantNameSnapshot,
        String productVariantName,
        String productShortNameSnapshot,
        String variantModeSnapshot,
        UUID promotionId,
        UUID statusId,
        String statusName,
        String status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {}

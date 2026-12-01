package com.lifecontrol.api.product.dto;

/**
 * The article a sales line states when it is written: everything the ticket needs to name what was sold, resolved
 * in the one statement the line writer already runs for the tax code.
 *
 * <p>It is a projection, not a payload — nothing serializes it. The four snapshot columns it is copied into live on
 * {@code sales_order_items} since {@code V81} and {@code V115}, and they are copied rather than joined when the order
 * is read: a rename in the catalog must not restate a document that was already closed, and a per-row join on the
 * read path would pay one statement per line.</p>
 *
 * @param taxCode the product's code, which every line copies together with its rate (ADR-0002 decision 6)
 * @param productName the product's full name; {@code products.name} is {@code NOT NULL}, so this is never absent
 * @param productShortName the product's curated short name, or {@code null} when the catalog states none, which is
 *     the case the ticket falls back from
 * @param variantName the variant's name; nullable in the catalog ({@code V1:406})
 * @param variantMode {@code SIMPLE} or {@code MULTI}, the authority the ticket's display rule reads
 */
public record LineArticleView(
        String taxCode, String productName, String productShortName, String variantName, String variantMode) {}

-- ============================================
-- V115 — the sales line states the article as the operator saw it: short name and variant mode
-- ============================================
-- `V81` gave a line the two names it sold (`product_name_snapshot`, `variant_name_snapshot`) and backfilled every
-- row that existed then. Since that file the two columns have had exactly one writer — the migration itself — and
-- the gap is recorded as deferred in `odd/tasks/money-first-class.md`: "a line written since V81 carries no name
-- snapshot … the writer that owes it is the same one that owes the rate". The writer lands in the same change as
-- this file, so the columns stop being a backfill and start being a statement.
--
-- WHAT THIS FILE ADDS, AND WHY TWO MORE COLUMNS RATHER THAN A JOIN. The ticket has to say which article a line
-- sold, and the rule the operator asked for is not expressible with the two names alone: a `SIMPLE` product shows
-- its **short name**, and a `MULTI` one shows the short name plus the variant. So the line needs the product's
-- short name (`products.short_name`, `V1:188`, nullable and curated by a human) and the product's variant mode
-- (`products.variant_mode`, `V54:37`, `NOT NULL` since `V54`).
--
-- They are copied instead of resolved when the order is read, for the reason `V81:182-184` states about the names:
-- a rename in the catalog must not restate a document that was already closed. Reading them on every load would
-- also pay one statement per line — the N+1 the purchase-order mapper refuses in as many words — where the line
-- writer already runs a single statement per line to resolve its tax code.
--
-- WHY THE SHORT NAME AND NOT THE FULL NAME IN ONE COLUMN. `product_name_snapshot` keeps the **full** name because
-- `FiscalDocumentSnapshotWriter.describe` builds the CFDI line description from it. Writing a short name there
-- would degrade a fiscal document, so the short name travels beside it, in its own column, and the screen composes
-- the label from both.
--
-- WHAT IT REFUSES. A line the backfill could not reach: `variant_mode_snapshot` is only `NULL` when the catalog
-- join below read nothing, because `products.variant_mode` is `NOT NULL`. A `NULL` short name is **not** refused —
-- `products.short_name` is nullable by design, and a product without one is a line that falls back to the full name
-- when it is displayed, which is a display rule and not a data defect.
--
-- NOT ADDED HERE. `attributes_snapshot` stays unmapped and unread, exactly as `V81` left it. No index: these
-- columns are read through the row the reader already has, never filtered on.

-- ─── 1. the window: the two catalog tables the backfill reads ─────────────────────────────────────
ALTER TABLE products         NO FORCE ROW LEVEL SECURITY;
ALTER TABLE product_variants NO FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
    v_forced text;
BEGIN
    SELECT string_agg(c.relname, ', ' ORDER BY c.relname)
      INTO v_forced
      FROM pg_class c
     WHERE c.relname IN ('products', 'product_variants')
       AND c.relkind = 'r'
       AND c.relforcerowsecurity;

    IF v_forced IS NOT NULL THEN
        RAISE EXCEPTION
            'V115 could not open its NO FORCE window on: %. The backfill joins these tables and would read '
            'nothing, leaving every line without the short name and mode it was written with and reporting '
            'success. See the window V57, V68 and V81 use, and ADR-0005 correction 3.', v_forced;
    END IF;
END $$;

-- ─── 2. the article as the screen names it ────────────────────────────────────────────────────────
ALTER TABLE sales_order_items
    ADD COLUMN product_short_name_snapshot VARCHAR(100),
    ADD COLUMN variant_mode_snapshot       VARCHAR(6);

-- ─── 3. the history, from the catalog as it stands today ─────────────────────────────────────────
-- The only state a migration has. It reaches every line through the keys `V1` declares:
-- `sales_order_items.product_variant_id` (`V1:499`, `NOT NULL`) and `product_variants.product_id` (`V1:402`).
UPDATE sales_order_items i
   SET product_short_name_snapshot = p.short_name,
       variant_mode_snapshot       = p.variant_mode
  FROM product_variants v
  JOIN products p ON p.id = v.product_id
 WHERE v.id = i.product_variant_id;

-- ─── 4. the self-check ────────────────────────────────────────────────────────────────────────────
-- `V81` can ask the same question about the product name, which is `NOT NULL`; here the column that is `NOT NULL`
-- in the catalog is `variant_mode`, so the mode is what proves the join ran. The short name is deliberately not
-- counted: a product without one is legitimate and is the case the display rule falls back from.
DO $$
DECLARE
    v_no_mode bigint;
BEGIN
    SELECT count(*) INTO v_no_mode FROM sales_order_items WHERE variant_mode_snapshot IS NULL;

    IF v_no_mode > 0 THEN
        RAISE EXCEPTION
            'V115 left % lines without variant_mode_snapshot, and every line names a variant whose product row '
            'exists (V1:402, V1:499). A snapshot that did not land means the products read matched no row — '
            'check the NO FORCE window at the top of this file — not a product without a mode: '
            'products.variant_mode is NOT NULL since V54.', v_no_mode;
    END IF;
END $$;

COMMENT ON COLUMN sales_order_items.product_short_name_snapshot IS
    'The product''s short name as the catalog gave it when the line was written, so the ticket names the article '
    'the way the operator saw it and a later rename cannot restate a closed document. Nullable because '
    'products.short_name is: a line without one shows the full product name.';

COMMENT ON COLUMN sales_order_items.variant_mode_snapshot IS
    'products.variant_mode (SIMPLE or MULTI) as it stood when the line was written. It is what the ticket''s '
    'display rule reads: a SIMPLE article shows its short name alone, a MULTI one shows the short name plus the '
    'variant. Frozen for the same reason the names are.';

-- ─── 5. the window closes, and a forgotten close fails this file instead of the next one ──────────
ALTER TABLE products         FORCE ROW LEVEL SECURITY;
ALTER TABLE product_variants FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
    v_unarmed text;
BEGIN
    SELECT string_agg(c.relname, ', ' ORDER BY c.relname)
      INTO v_unarmed
      FROM pg_class c
     WHERE c.relname IN ('products', 'product_variants')
       AND c.relkind = 'r'
       AND NOT (c.relrowsecurity AND c.relforcerowsecurity);

    IF v_unarmed IS NOT NULL THEN
        RAISE EXCEPTION
            'V115 opened a NO FORCE window and did not close it on: %. That table is readable by its owner '
            'without a tenant scope, which is the state ADR-0005 correction 3 refuses.', v_unarmed;
    END IF;
END $$;

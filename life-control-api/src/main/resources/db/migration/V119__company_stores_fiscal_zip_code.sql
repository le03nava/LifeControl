-- ============================================
-- V119 — S5/S6 of `lugar-expedicion-from-store` (issue #1114): the store's own fiscal postal code
-- ============================================
-- `odd/tasks/lugar-expedicion-from-store.md`, spec S5, and decision ADR-0009
-- (`docs/adr/0009-store-place-of-issue.md`):
--
--   «Columna fiscal propia en la tienda: `company_stores.fiscal_zip_code VARCHAR(5)` nullable con CHECK de
--     5 dígitos (espeja compañía y cliente, V102/V107). Si la tienda no la declara, cae a
--     `companies.fiscal_zip_code` y el documento sale idéntico a hoy.»
--
-- One nullable column, and each part of it is a decision:
--
--   * `fiscal_zip_code VARCHAR(5)` — the store's own place of issue, five digits, in a **named** `CHECK`
--     (`ck_company_stores_fiscal_zip_code`) that mirrors `companies.fiscal_zip_code` (V102) and
--     `customers.fiscal_zip_code` (V107). It is deliberately not `addresses.zip_code` (through
--     `company_stores.address_id`): that is the store's mailing address, a field whose shape nothing
--     checks, and a fiscal fact sharing a column with a mailing address is one nobody can rely on later.
--   * WHY IT IS NULLABLE, AND WHY THIS FILE NEEDS NO BACKFILL AND NO `NO FORCE` WINDOW. S5 is explicit that
--     a store that declares none falls back to `companies.fiscal_zip_code` and produces the same document as
--     today, so a store with `fiscal_zip_code IS NULL` is a complete row — every existing store is one, and
--     nothing here rewrites them. `company_stores` is armed with `ENABLE` + `FORCE` since `V53`/`V64`, so
--     `FORCE` is what makes the policy apply to the table's owner, which is the role Flyway runs as; an
--     `UPDATE` backfill would match zero rows and report success. Nothing here reads a row: one `ADD COLUMN`
--     and one constraint that admits NULL are structural changes, and a structural change is not affected
--     by a policy that filters rows. Opening a window this file does not need would be a hole, not a habit
--     (the same sentence `V102` and `V107` write for the same reason).
--   * WHY THE CONSTRAINT IS NAMED. A violation must name the rule it broke, like
--     `ck_companies_fiscal_zip_code` (V102) and `ck_customers_fiscal_zip_code` (V107): an operator who reads
--     `ck_company_stores_fiscal_zip_code` knows to look at the store's postal code, and a reader of
--     `information_schema` can assert the rule exists without parsing a message. Its `IS NULL` branch is the
--     half that keeps every store that predates this migration savable.
--   * WHY `VARCHAR` AND NOT `CHAR`. The shape is exactly five digits, as the authority declares it, and
--     `CHAR` pads on read — a padded `'22000'` is not a postal code, and padding would make the regex above
--     judge trailing spaces instead of the value.
--
-- Forward-only and additive: dropping the constraint and the column restores V118's shape exactly, and no
-- other column, policy or grant is touched.
-- ============================================

ALTER TABLE company_stores ADD COLUMN fiscal_zip_code VARCHAR(5);

ALTER TABLE company_stores
    ADD CONSTRAINT ck_company_stores_fiscal_zip_code
    CHECK (fiscal_zip_code IS NULL OR fiscal_zip_code ~ '^[0-9]{5}$');

COMMENT ON COLUMN company_stores.fiscal_zip_code IS
    'S5: the store''s own place of issue, five digits, frozen onto fiscal_document.lugar_expedicion at stamp '
    'time. NULL means the store declares none and the document falls back to companies.fiscal_zip_code, '
    'producing today''s document unchanged. Deliberately NOT addresses.zip_code, which is a mailing field '
    'with no shape.';

-- ─── the self-check, and what it deliberately does not assert ────────────────────────────────────────
-- Structural only. A row-count self-check ("every existing store still has NULL and no row was backfilled")
-- cannot be written here honestly: `company_stores` is `ENABLE` + `FORCE` since `V53`/`V64`, so the owner
-- that runs this file reads zero rows of it and a count would pass over no data at all — the mode of failure
-- `V102` and `V107` record. What a structural read CAN prove is that the column is nullable, the named rule
-- exists and admits NULL, and this file did not disturb the tenancy it was not about.
DO $$
DECLARE
    v_columns  integer;
    v_checks   integer;
    v_policies integer;
    v_forced   boolean;
BEGIN
    SELECT count(*) INTO v_columns
      FROM information_schema.columns
     WHERE table_schema = 'public'
       AND table_name = 'company_stores'
       AND column_name = 'fiscal_zip_code'
       AND data_type = 'character varying'
       AND is_nullable = 'YES';

    IF v_columns <> 1 THEN
        RAISE EXCEPTION
            'V119 expected company_stores.fiscal_zip_code as a nullable VARCHAR and found % matching column(s). '
            'S5 makes the store-level place of issue optional to sell, so a required column would refuse every '
            'existing store and every store that keeps falling back to the company zip.', v_columns;
    END IF;

    -- `pg_get_constraintdef` is read instead of assuming it, and matched on the substring rather than the
    -- exact rendering, because PostgreSQL rewrites the expression with its own parentheses. The `IS NULL`
    -- branch must be there: without it every store created before this migration becomes unsavable.
    SELECT count(*) INTO v_checks
      FROM pg_constraint
     WHERE conrelid = 'company_stores'::regclass
       AND contype = 'c'
       AND conname = 'ck_company_stores_fiscal_zip_code'
       AND pg_get_constraintdef(oid) LIKE '%IS NULL%';

    IF v_checks <> 1 THEN
        RAISE EXCEPTION
            'V119 expected the named CHECK constraint ck_company_stores_fiscal_zip_code on company_stores and '
            'found % matching it with its NULL branch. The five-digit shape is the schema''s half of the rule: '
            'without it a writer that bypasses the API can store a postal code the authority never accepts.',
            v_checks;
    END IF;

    -- The tenancy this file is not about: still ENABLE + FORCE, still one policy, still keyed by `company_id`.
    SELECT count(*), bool_and(c.relforcerowsecurity)
      INTO v_policies, v_forced
      FROM pg_policy p
      JOIN pg_class c ON c.oid = p.polrelid
     WHERE p.polrelid = 'company_stores'::regclass;

    IF v_policies IS DISTINCT FROM 1 OR v_forced IS DISTINCT FROM true THEN
        RAISE EXCEPTION
            'V119 read company_stores as % policies with FORCE=%. This file adds one nullable column and has no '
            'reason to touch the tenant machinery; a policy that moved here is an unbounded cross-tenant read.',
            v_policies, v_forced;
    END IF;
END $$;

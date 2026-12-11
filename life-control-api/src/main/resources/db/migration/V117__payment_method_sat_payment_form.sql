-- ============================================
-- V117 — the payment-method catalog states the authority's payment form
--        (S1 of `odd/tasks/cfdi-payment-form.md`, issue #1105)
-- ============================================
-- WHY THE CODE IS A COLUMN AND NOT A NAME MAP. An `Ingreso` CFDI must state `FormaPago` — the authority
-- refuses it as `301 [Error #CFDI40999] La forma de pago es requerida para el tipo de comprobante
-- Ingreso` — and until this file the value had no origin anywhere in the schema: `payment_methods`
-- (`V1:302-310` plus `is_cash` in `V83:44`) carries display names only, and `sales_orders` stopped
-- naming a method when `V87` dropped `payment_method_id`. The four codes this file backfills are the real
-- `c_FormaPago` values of the four rows `V3:384-398` seeds; reading them off the names at stamp time
-- instead would be the recollection `V109:33-46` and ADR-0007 decision 11 forbid, and it would be wrong
-- the first time an operator renames a catalog row or adds a fifth method.
--
-- WHY THE COLUMN IS NULLABLE, WHICH IS THE HALF THIS FILE DELIBERATELY DOES NOT CLOSE. `S1` says "A row
-- with no code stays possible and is refused by name when a sale paid with it is stamped, instead of
-- being sent as a blank". A `NOT NULL` here would refuse the *catalog edit* of an operator who has not
-- looked the code up yet, and the refusal that matters belongs where the document is written — a
-- document that cannot state a `FormaPago` is never sent with the attribute missing (`S3`). What this
-- file owes instead is that leaving a row without a code is **never silent**: the self-check below names
-- every such row in the migration log, and the writer refuses that sale by name.
--
-- WHY THERE IS NO `CHECK` ON THE VOCABULARY, AND THAT IS NOT AN OMISSION. The closed-set rule of `V109`
-- (`ck_fiscal_document_tipo_comprobante`, `ck_fiscal_document_metodo_pago`) applies to value sets this
-- tree states itself. `c_FormaPago` is the authority's catalog, reissued on its own schedule, and its
-- full set is stated nowhere here — so a `CHECK … IN ('01','03','04','28')` would refuse a legal document
-- the day the operator needs `02`, `05` or `99`, which is exactly the failure decision 11 names. The
-- column is typed and indexed by nothing; the vocabulary lands with whoever needs it, the same way
-- `exportacion`, `tax_object` and `cancellation_motive` were left in `V109`.
--
-- WHAT THIS FILE DOES NOT DO, named so it is not discovered in the diff:
--   * **No `NOT NULL`, no default.** A default here would be a code invented by the schema for a method
--     nobody declared, and every sale paid with that method would stamp as the wrong form instead of
--     being refused.
--   * **No matching by anything but the seeded name, lower-cased.** A deployment where an operator
--     renamed `Efectivo` keeps its row without a code and the self-check says so by name. Guessing a
--     code for a renamed row is the recollection this file exists to avoid.
--   * **No second copy of the code.** `fiscal_document.forma_pago` stays what it is: the snapshot the
--     document was stamped with (`V109:126`), filled from this column at write time and never joined
--     back to it.

ALTER TABLE payment_methods ADD COLUMN sat_payment_form_code VARCHAR(2);

COMMENT ON COLUMN payment_methods.sat_payment_form_code IS
    'The authority''s c_FormaPago code for this method (S1 of odd/tasks/cfdi-payment-form.md). Nullable '
    'on purpose: a row without one is refused by name when a sale paid with it is stamped, never sent '
    'as a blank. Stored, never derived from payment_method_name.';

-- ─── 1. the four rows `V3` seeded, with their real c_FormaPago code ───────────────────────────────
-- Keyed on the seeded name, lower-cased, and only where the column is still null: a row an operator
-- already gave a code keeps it, because this file backfills a default it did not choose, not a value it
-- owns.
UPDATE payment_methods
   SET sat_payment_form_code = seeded.code
  FROM (VALUES
        ('efectivo',       '01'),  -- c_FormaPago 01: Efectivo
        ('transferencia',  '03'),  -- c_FormaPago 03: Transferencia electrónica de fondos
        ('tarjeta crédito', '04'), -- c_FormaPago 04: Tarjeta de crédito
        ('tarjeta débito', '28')   -- c_FormaPago 28: Tarjeta de débito
       ) AS seeded(name, code)
 WHERE lower(payment_methods.payment_method_name) = seeded.name
   AND payment_methods.sat_payment_form_code IS NULL;

-- ─── 2. the self-check ─────────────────────────────────────────────────────────────────────────────
-- Reads the catalog and the schema, never a row it did not write, and raises on the two claims this file
-- makes. Everything it can observe about the backfill is observed; what it must not do is fail a
-- deployment whose catalog was legitimately renamed, so the rows left without a code are named in a
-- NOTICE instead of an exception — silence is the state that produced issue #1105.
DO $$
DECLARE
    v_column     text;
    v_unfilled   text;
    v_without    text;
    v_left       integer;
BEGIN
    -- 2a. the column exists.
    IF NOT EXISTS (
        SELECT 1
          FROM pg_attribute a
         WHERE a.attrelid = 'public.payment_methods'::regclass
           AND a.attname = 'sat_payment_form_code'
           AND a.attnum > 0
           AND NOT a.attisdropped)
    THEN
        RAISE EXCEPTION 'V117 reads payment_methods.sat_payment_form_code as absent. An Ingreso CFDI states '
                        'a c_FormaPago code and nothing else in this schema can supply it.';
    END IF;

    -- 2b. it holds two characters and admits no value.
    SELECT string_agg(e.claim, ', ' ORDER BY e.claim) INTO v_column
      FROM (VALUES ('two characters'), ('nullable')) AS e(claim)
     WHERE NOT EXISTS (
           SELECT 1
             FROM information_schema.columns c
            WHERE c.table_schema = 'public'
              AND c.table_name = 'payment_methods'
              AND c.column_name = 'sat_payment_form_code'
              AND ((e.claim = 'two characters' AND c.character_maximum_length = 2)
                OR (e.claim = 'nullable' AND c.is_nullable = 'YES')));

    IF v_column IS NOT NULL THEN
        RAISE EXCEPTION 'V117 reads payment_methods.sat_payment_form_code as %, and S1 states both: the code '
                        'is two characters, and a catalog row without one stays possible so the refusal '
                        'lands at stamp time by name instead of at catalog-edit time.', v_column;
    END IF;

    -- 2b. every seeded row that still exists carries the code this file gives it.
    SELECT string_agg(e.name, ', ' ORDER BY e.name) INTO v_unfilled
      FROM (VALUES
            ('efectivo','01'), ('transferencia','03'), ('tarjeta crédito','04'), ('tarjeta débito','28')
           ) AS e(name, code)
     WHERE EXISTS (SELECT 1 FROM payment_methods pm WHERE lower(pm.payment_method_name) = e.name)
       AND NOT EXISTS (
           SELECT 1 FROM payment_methods pm
            WHERE lower(pm.payment_method_name) = e.name
              AND pm.sat_payment_form_code = e.code
           );

    IF v_unfilled IS NOT NULL THEN
        RAISE EXCEPTION 'V117 backfilled % and the row does not carry the code it names. A seeded payment '
                        'method without its c_FormaPago code stamps a document the authority refuses, so '
                        'this is not a warning.', v_unfilled;
    END IF;

    -- 2c. the rows this file leaves without a code are named, because each one is a sale that will be
    -- refused at stamp time until somebody sets it.
    SELECT count(*), string_agg(pm.payment_method_name, ', ' ORDER BY pm.payment_method_name)
      INTO v_left, v_without
      FROM payment_methods pm
     WHERE pm.sat_payment_form_code IS NULL;

    IF v_left > 0 THEN
        RAISE NOTICE 'V117 leaves % payment method(s) without a c_FormaPago code: %. A sale paid with one '
                     'of them is refused by name when it is stamped, never stamped with the attribute '
                     'missing (see odd/tasks/cfdi-payment-form.md, D4).', v_left, v_without;
    END IF;
END $$;

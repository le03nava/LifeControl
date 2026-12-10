# ODD feature: cfdi-payment-form

**Repository**: LifeControl — `life-control-api` (a migration, the `paymentmethod` catalog, the `fiscal` writer and its tests)
**Branch**: `feat/cfdi-payment-form`, cut from `origin/main` @ `22b55642`
**Status**: implemented — the payment-method catalog carries the authority's `c_FormaPago` code, `V117` backfills the four seeded rows, and the fiscal writer states `FormaPago` on an `Ingreso` document from the method the sale was paid with, refusing by name the two cases that cannot state one (no code on the catalog row, more than one distinct non-voided method). Nothing is deferred; the Angular catalog screen is a non-goal with its reason recorded in `D3`.
**Created**: 2026-12-10 · **Risk**: items 1 and 3 — item 1 because a stamped document is irreversible once the authority seals it, so the `FormaPago` this unit starts stating is a fiscal fact that can never be corrected in place; item 3 because `payment_methods` is a catalog already consumed by the sale charge (`SalesOrderService` reads `is_cash`) and by its ABM endpoints, so the column and the two DTOs change a shape under callers the issue does not name.

## Specs

**S1** — *The catalog carries the code, and it is stored, never inferred.* `payment_methods` carries the
authority's `c_FormaPago` code as its own column; a migration backfills the four seeded rows with their
real value (`Efectivo → 01`, `Transferencia → 03`, `Tarjeta Crédito → 04`, `Tarjeta Débito → 28`) and the
catalog read returns it. The column is **nullable**, because the issue states that *"A row with no code
stays possible and is refused by name when a sale paid with it is stamped, instead of being sent as a
blank."* Nothing derives the code from `payment_method_name`, and no value is pinned from recollection
(`V109:33-46`, ADR-0007 decision 11).

**S2** — *The document states it and the seal carries it.* A sale paid with one method stamps an `Ingreso`
document whose `cfdi:Comprobante` declares `FormaPago` equal to that method's code, and the sealed
`cadena original` carries it. The committed stylesheet already selects the attribute
(`cadenaoriginal_4_0/cadenaoriginal_4_0.xslt:65`, before `@MetodoPago` at `:95`), so what changes is that
the row finally holds a value.

**S3** — *A document that cannot state one is refused before the row is written, by name.* Mirrors the
`PUE` refusal (`FiscalPaymentMethod.java:59-63`): a sale whose payment cannot yield a `c_FormaPago` code
is refused **in the writer, before its first write**, and is never sent to the authority with the
attribute missing. The refusal names the sale and what is missing — never a blank sent as a value.

**S4** — *Mixed tender is decided and enforced, and `D1` is the rule.* `D1` — **"mixed tender" means more
than one distinct non-voided payment method, not more than one row.** Two `sale_payment` rows naming the
same method are one method (paying in two notes is not mixed tender), and a row voided through
`sale_payment_void` does not count, because a void is an appended row in this schema and not a state.
Zero distinct methods, more than one, or one whose catalog row declares no code are each refused by name.
Silence is not an option: it is the state that produced the report.

**S5** — *The assertions that pinned the absence flip to pin the value.*
`FiscalCfdiXmlBuilderIntegrationTest.java:164-166` — whose message reads *"FormaPago is conditional in
the fourth revision and the row states none yet"* — flips to assert the value;
`FiscalDocumentSnapshotWriterIntegrationTest.java:240` (`assertThat(document.get("forma_pago")).isNull()`)
follows, and so does the golden `cadena original` in `seal/FiscalCadenaOriginalTest.java:71`. `D2` —
**there is one golden string, not two**: the issue names `:60,72`, and only `:71` carries a literal,
because `FormaPago` is `Opcional` in `includes/utilerias.xslt:12-15` and today emits nothing.

**S6** — *The gate passes.* `cd life-control-api && ./gradlew spotlessCheck spotbugsMain test` passes, and
`FiscalDocumentSchemaMigrationIntegrationTest` / `FiscalDocumentSnapshotMigrationIntegrationTest` cover the
new column.

## Decisions

| # | Decision | Why |
| --- | --- | --- |
| D1 | Mixed tender = more than one **distinct non-voided** method; refused by name | The issue's literal wording ("more than one method") rejects a sale paid in two notes of the same method, and ignores that `V83` appends voids as rows — a sale with a voided cash payment plus a card payment has two live rows and one real method |
| D2 | One golden string to rewrite, not two | Measured: `seal/FiscalCadenaOriginalTest.java:71` is the only literal |
| D3 | The Angular catalog screen is out of scope | The ABM **endpoint** already exists (`PaymentMethodController`: `POST`, `PUT`, `DELETE`, `PATCH /{id}/enable`), so the code becomes editable through it; the field on the catalogue's Angular screen is its own surface, and the issue's own acceptance criteria never name it. The operational consequence is recorded in `D4` instead of being silently carried |
| D4 | The code is nullable on write, and the refusal is the guard | The issue's own words. The consequence is named rather than hidden: a method created through the ABM without a code makes every sale paid with it un-invoiceable until the code is set, so the refusal message says which catalog row to edit |
| D5 | `MetodoPago` is untouched | The issue's non-goal, and `PUE` still arrives from `V109:125`'s default |

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S1 | `V117__payment_method_sat_payment_form.sql`: `payment_methods.sat_payment_form_code VARCHAR(2)` nullable with its `COMMENT`, plus the backfill of the four seeded rows by the names `V3:384-398` wrote, case-insensitive and only where the column is still null, with the `V109` self-check shape | `V117__payment_method_sat_payment_form.sql`; migration suites |
| T2 | S1 | The catalog reads and writes the code: `PaymentMethod` (entity), `PaymentMethodRequest`, `PaymentMethodResponse`, `PaymentMethodService` | `paymentmethod/**`; its tests |
| T3 | S3, S4 | The refusal family: what a sale's `c_FormaPago` is, read from its non-voided `sale_payment` rows and the catalog, and the by-name refusal when it cannot be stated | `fiscal/exception/**`, the resolver and its unit test |
| T4 | S2, S3, S4 | The writer states it: `FiscalDocumentSnapshotWriter` resolves and writes `forma_pago`, and `FiscalDocument.formaPago` stops being `insertable = false` | `FiscalDocumentSnapshotWriter`, `FiscalDocument` |
| T5 | S5, S6 | The flip and the gate: the three assertion surfaces, the schema/snapshot migration suites, `spotlessCheck spotbugsMain test` | the three surfaces (`FiscalCfdiXmlBuilderIntegrationTest`, `FiscalDocumentSnapshotWriterIntegrationTest`, `seal/FiscalCadenaOriginalTest`), the `V117` assertions in `FiscalDocumentSchemaMigrationIntegrationTest`, the four writer cases and the catalog cases in `paymentmethod/**`; `spotlessCheck spotbugsMain test` → **5372 tests, 0 failed** (`L4`) |

## Log

**L1** — the user's request, verbatim:

> puedes revisar el issue 1105

> arranca la implementacion

**L2** — the review that scoped this unit, verified against the tree at `19831642` and `22b55642`: every
code and schema claim of the issue holds (`CfdiXmlBuilder.java:189-193` drops the attribute silently;
`FiscalDocument.java:214` is `insertable = false, updatable = false`; `V109:126` gives `forma_pago` no
default while its three siblings have one; `FiscalDocumentSnapshotWriter.java:358-360` returns the
constant `PUE` and reads no payment row; `payment_methods` never had a `sat_*` column — `V83:44` is its
only `ALTER`; the four seeds at `V3:384-398` carry display names only). Two claims corrected: the ABM
**does** exist (`PaymentMethodController` has full CRUD under `ADMIN`/`PAYMENT_METHOD`), which removes the
issue's open question 2, and there is **one** golden `cadena original`, not two (`D2`). One gap closed by
deciding rather than deferring: mixed tender (`D1`), because voids and same-method rows would otherwise
turn a correct refusal into a wrong one. One consequence surfaced instead of carried: a catalog row with
no code becomes an invoicing block, so the column stays nullable and the refusal names the row (`D4`).

**L3** — `odd/tasks/` was grepped for `FormaPago` / `forma_pago` and has **zero** literal hits: `S13` of
`odd/tasks/cfdi-fiscal-document.md:51` names *"the payment form and the payment method are conditional in
the authority's schema"* in English and never specifies it, which is the state this unit changes.

**L4** — `T5` landed, and the two facts worth keeping are the fixture and the position in the chain.

*The fixture is the rule's, not the other way round.* `FiscalDocumentSeed` now creates its own
`payment_methods` row carrying `sat_payment_form_code = '01'` and one non-voided `CHARGE` for the sale's total,
so every fiscal suite pays for the sale it completes. The RED was measured, not assumed: with that insert
disabled, `FiscalCfdiXmlBuilderIntegrationTest` failed **7 of 7** with
`FiscalPaymentFormNotStateableException.ofNoPayment` raised at
`FiscalDocumentSnapshotWriter.java:397` from `createDraft:311`; restored, the same suite is green. Three
consequences were followed rather than papered over, all inside the fiscal suites: the payment's own
`COLLECTION` entry (`V100`'s `trg_sale_payment_post_collection`) makes a seeded company's book two entries instead
of one, so `FiscalDocumentBooksSeamIntegrationTest` compares the whole book before and after a stamp instead of
reconstructing the count, and names the collection as the projection's; and the append-only `sale_payment` row
pins `sales_orders`, so the two suites whose `@AfterEach` deletes a committed company now remove the payment on
the container's login with `SET LOCAL session_replication_role = replica` — the mechanism those suites already use
for `fiscal_document` and `TenantFixtures.deleteBook` uses for `account_entry`.

*The field's position in the `cadena original` was observed, not pasted.* With the previous golden literal in place
the transform answered `||4.0|2026-11-15T10:15:30|01|30001000000400002434|351.50|…`, which is `FormaPago` between
`Fecha` and `NoCertificado` — the order `cadenaoriginal_4_0.xslt:65` states, before `@MetodoPago` at `:95`. The
vector in `seal/FiscalCadenaOriginalTest` states `FormaPago="01"` now, because a document the tree can no longer
produce would leave that position unproven, and the count of literals to rewrite is still **one** (`D2`).

The new coverage: the writer refuses, before its first write, a sale whose single method declares no code
(`documentsOf(…) == 0`, and no line either) and a mixed-tender sale (`2 distinct payment methods`), and states the
code when two charges name the same method (`D1`); `FiscalDocumentSchemaMigrationIntegrationTest` reads
`payment_methods.sat_payment_form_code` back as `character varying:2:YES` and the `V117` backfill as
`efectivo=01,tarjeta crédito=04,tarjeta débito=28,transferencia=03`, keyed by the lower-cased name and with a
missing row surfacing as `NONE`; `paymentmethod/**` covers the code's round trip through create/read/update, the
`null` that clears it on an edit, the blank that normalizes to `null` instead of a 400, and the one-digit code the
controller refuses with a 400. Gate: `spotlessCheck spotbugsMain test` → **5372 tests, 0 failed, 0 skipped**.

**L5** — independent verification, run by a separate reader over this same working tree, one verdict per
`S#`: **all six MET, no blockers**, and the gate observed there once more (`1206 suites, 5372 tests, 0
failures, 0 errors, 0 skipped`; spotbugs `main.xml` = 0 bug instances). Three of its findings are the ones
to keep, because each one replaced a claim with an observation:

*The chain position and the codes were probed outside the suites.* A fresh Postgres 16 `payment_methods`
read the column back as `character varying | 2 | YES` with no default and no constraint beyond the primary
key and the unique name, the four backfilled values landed as `01/04/28/03`, and a fifth renamed row was
named by `V117`'s `NOTICE` instead of being guessed; the agent also ran the committed stylesheet itself and
fed the committed vector to it, reproducing the golden string byte for byte with `01` at index 4. That is
`S2`'s seal half observed rather than inferred from the test that asserts it.

*Risk item 3 was answered by looking at the consumers.* The two Angular models that call
`GET /api/payment-methods` declare `{id, paymentMethodName}` and `{id, paymentMethodName, isCash?}`, so the
added field is additive and no Angular path edits a payment method at all — nothing can clear a code from
the app. The Java readers of the catalog (`SalesOrderService` for `isCash`, `PurchaseOrderService` for
`enabled`) never touch the new component, and the only `new PaymentMethodResponse(` is the service's own.
The clearing is possible by design, is stated in `PaymentMethodRequest`'s javadoc and in the service, and
is surfaced at stamp time by the refusal naming the row (`D4`).

*Two costs of this unit are named instead of hidden.* First, `CfdiXmlBuilder`'s omission branch (`null` → no
attribute) now has **no** test: the vector that proved it is the one `S5` required rewriting, and the branch
is unreachable through the writer, which either states a code or refuses. Adding it back would mean a
hand-built `FiscalDocument`, which is exactly the second account of the frozen row set
`FiscalCfdiXmlBuilderIntegrationTest`'s own javadoc refuses; the behavior is unchanged and untouched by this
diff, and this sentence is what a later reader gets instead of a test. Second, the generated OpenAPI
description of `PUT /api/payment-methods` still reads "Updates an existing payment method" and does not
state the whole-method semantics that clears the code — pre-existing vagueness, not introduced here, and
recorded as follow-up work rather than fixed after verification.

**L6** — the three slices, as the branch carries them, measured with `git diff --stat` by authored lines:
**377** for the catalog (column, backfill, self-check, entity, the two DTOs, the service and its suites),
**693** for the fiscal behavior together with the fixtures and the three flipped surfaces, and **151** for this
record. The middle one is past the advisory ~400 budget on purpose and not by drift: the behavior cannot land
without the fixtures that make it observable — a writer that refuses a sale with no payment turns every fiscal
fixture red in the same commit — so splitting it would leave a commit whose suite does not pass, which is the one
property a slice is not allowed to have. A larger slice was the trade instead of a temporarily red one. Whether
the delivery is one pull request or a chain is the maintainer's decision, not this record's.

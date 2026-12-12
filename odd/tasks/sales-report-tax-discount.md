# Sales report for tax and discount reconciliation

Issue #1121 — the third report of the family the period cut opened (#1117 → PRs #1118, #1119, and #1120 →
PRs #1124, #1125). Two groupings over the range the other two already read: what was charged as tax, by the
code and rate that produced it, and what the discounts cost, split between what a promotion explains and what
it does not.

**Status**: implemented — T1 resolved the join against the fiscal documents before the contract was written,
and T2–T8 are the read-only endpoint in the `salesreport` package plus the screen, its tests and the menu
entry. Nothing is deferred: the fiscal column is either earned by evidence or absent from the contract, and
T1 says which, with the reason.

**Created**: 2026-12-13 · **Risk**: item 2 — the unit adds an endpoint that reads one company's charged tax
and discounts, and it must never read another's; the guard is `@PreAuthorize` plus `TenantScopeFilter`
stating the path's company, and the failure mode is a report that looks clean because row-level security
filtered every row instead of failing. Items 1, 3, 4 and 6 do not apply: no schema change and no write to
application data (the endpoint is `@Transactional(readOnly = true)` and the package is already seeded by
`V118`), no migration, no existing contract modified, no concurrency. Item 5 does not apply: no dependency,
no CI, no deploy surface. Item 3 is considered and refused: the response is new, and the only shared surface
the change touches is the `salesreport` package's own controller, whose two existing paths are unchanged.

## Specs

**S1** — The report is the third of the family the period cut opened, and it inherits instead of re-deciding.
Verbatim from #1121: *"This is the third report of the family the period cut opened (#1117)."* and *"The same
list #1117 established: money read as stored, no cross-currency totals, only `COMPLETED`, snapshots for
names, tenant from the path, `lc-admin` / `lc-sales`, `salesreport` package, `@Transactional(readOnly =
true)`."*

**S2** — Two groupings over one range. Verbatim: *"Two groupings over the same range: `(currency, store,
tax_code, tax_rate)` with base, tax and total, so the tax charged is readable by the code and rate that
produced it; and the discount split between what a promotion explains and what does not."*

**S3** — The fiscal join is decided by evidence before the contract exists. Verbatim: *"**Whether the report
reconciles against the fiscal documents at all.** `fiscal_documents` exists and is written by its own slice,
but nobody has verified which of its numbers correspond to a line's `tax_amount` and whether the two are
meant to agree per document, per period or not at all (a cancelled CFDI, a global invoice, or a document
stamped under a different regime would each break a naive comparison). That join is **unverified** and is the
first task of the unit: it either earns its column with evidence or the report stays on the sales side."*

**S4** — The facts the report reads are already frozen by the schema, and that is why it can exist at all.
Verbatim: *"Every line snapshots its tax code, rate and amount, so a later rate never restates history"*
(`sales_order_items.tax_code`, `tax_rate`, `tax_amount`); *"The zero-rate codes are decided in one place"*
(`TaxCodeService.ZERO_RATE_CODES`); *"Discounts are stated per line and per document, and a promotion is
named per line"* (`discount_applied`, `sales_orders.discount_total`, `promotion_id`).

**S5** — Out of scope, verbatim: *"Filing of any kind, DIOT, rate editing (that is `/tax-rates`), new tax
rules, and the frontier 8% question, which belongs to `tax_rate`, not to a report."*

**S6** — The shape of the work, verbatim: *"One unit, plus one explicit unknown that has to be resolved
before the contract is written."*

**S7** — **Derived from the family, and named here because the issue does not name it.** A cancelled line of a
completed order keeps `enabled = true`, keeps its derived tax and stays inside its document's `tax_total`
(cancelling writes only `status`), so excluding it from the money without stating it would make this report
silently disagree with the documents it exists to be checked against. The fork was resolved once, by #1120:
exclude the line from the money and state it per bucket. This report inherits that resolution — `cancelledLines`
per bucket and per total — rather than deciding it again or leaving it out.

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S3 | Resolve the unknown before any contract: read `fiscal_documents`'s declared numbers and the writer that fills them, and state whether a per-document join against a line's `tax_amount` is sound, ambiguous or absent — with `path:line` evidence, and the ruling recorded in this record | this record, T1 findings |
| T2 | S1, S4 | The tax grouping: one statement per `(currency, store, tax_code, tax_rate)` with base, tax and total, from the line's own snapshots, on the range and state filter the family shares | `TAX_BUCKETS`; suite 14 cases / 0 failures |
| T3 | S2 | The discount split: `promotion_id` explained versus not, per bucket, from the derived line and document columns | `DISCOUNTS`; the promoted/unexplained case |
| T4 | S1 | The contract, the path and the gate: DTOs, an endpoint under `/api/companies/{companyId}/sales-reports/`, `@Transactional(readOnly = true)` on every public method, `lc-admin`/`lc-sales` | full API suite 1,217 classes / 5,453 tests / 0 failures, re-run after merging `origin/main` |
| T5 | S3 | The fiscal column, **only if T1 earns it** — otherwise the limit is stated in the record and in the screen copy instead of being invented. **Ruling: not written.** T1 found the comparison already enforced by the database at stamp time and the join unsound as a report (see `L3`) | this record, `L3` |
| T6 | S1, S6 | The screen under `/reports/`, reading the endpoint, with `MoneyPipe` and no figure while the read is pending | `tax-discount.spec.ts` 12 cases; `features/reports` 55 |
| T7 | S1 | The menu entry for the roles the route admits, and the route itself under the `.routes.ts` that owns the child | `header.spec.ts` 97 cases |
| T8 | S1 | The contracts this repo keeps in prose: `AGENTS.md`, and the documentation of the endpoint's limits | `AGENTS.md` section; this record |

## Log

**L1** — The human's requests, verbatim, in two messages: *"el issue 1121?"* followed by *"aprubalo e
inica"* (2026-12-13). The second one is the authorization: it applies `status:approved` and opens the unit.

**L2** — `status:approved` was applied to #1121 by direct maintainer instruction and the provenance is
commented on the issue, with the reason the repo already states for #1117: the decision is the maintainer's,
the label application is mechanical, and the comment exists so the label is not read as the agent approving
itself.

**L3** — T1's verdict, and why the contract carries **no** fiscal block. The evidence, `path:line`:

- The correspondence the report would check **is already enforced by the database, at stamp time**:
  `V109:359` refuses a stamped document whose `tax_transferred` differs from the sale's `tax_total`, `V109:433`
  refuses one whose line `tax_amount` differs from the sale line's own, and the tolerance is one minor unit of
  the document's currency (`V109:352-355`, deferred trigger `WHEN (NEW.status = 'STAMPED')`, `V109:457-462`).
  A report over stamped documents would restate an invariant the schema cannot violate.
- The writer copies the sale's stored parts instead of recomputing them: `tax_transferred = sale.getTaxTotal()`
  (`FiscalDocumentSnapshotWriter.java:864-868`) and per line `item.getTaxAmount()` (`:765`), which is exactly
  what this report groups. The two sides are one number, not two.
- **It is not a row per sale, so a naive join is wrong in both directions.** `fiscal_document` is a history: many
  `DRAFT` attempts per sale (`uq_fiscal_document_attempt`), one `STAMPED` at most (partial unique,
  `V108:144`, and `FiscalDocumentStamper.java:451-457`), plus a **cancellation row that copies the money
  verbatim** (`FiscalDocument.java:433-439`, `uq_fiscal_document_cancels` `V108:108`) while the original keeps
  `status = 'STAMPED'`. So a join double-counts a cancelled invoice, and every charged sale never stamped — the
  normal case, since stamping is a separate, optional attempt — reads as zero.
- The document has **no store column**, and its `tasa_o_cuota` is `NULL` on exempt and not-subject lines
  (`V109:226-230`), so the report's own group key cannot be built from the fiscal side at all.
- Absent from the tree, therefore not a hazard: a credit note (`V109:132` admits `tipo_comprobante = 'I'` only),
  a global invoice (the node exists only in the SAT stylesheet), and a document aggregating several sales
  (`ck_fiscal_document_source_type` admits `SALES_ORDER` only, `V108:84`).

**The ruling, then, is the issue's own fallback**: the report stays on the sales side, and the limit is stated
here and on the screen instead of being reinvented as a column. What a correct fiscal comparison would need —
excluding cancellation rows, and reporting the never-stamped population separately — is recorded as the shape of
a **separate** unit, not as a deferred task of this one: it would be a reconciliation report over the fiscal
side, whose denominator is `STAMPED` documents and not charged sales.

**L4** — Independent verification returned S1, S2, S4 and S7 met with three advisories and no blockers, and two of
them changed the branch:

- **The suite did not pin the annotation that makes the numbers true.** Removing `@Transactional(readOnly = true)`
  left the suite at 12 passed / 0 failed, because every case is itself `@Transactional` — the scope the read
  depends on was the test's, not the method's. The case that fixes it runs `NOT_SUPPORTED`, commits one tenant,
  sets only the `TenantScope` thread-local, asserts the three lists are non-empty, and then asserts the same read
  is empty once the scope is cleared. It is the risk item 2's evidence, measured instead of argued.
- **The cancelled discount was excluded and not stated.** The tax side names its cancelled money; the discount side
  did not, so a store with a cancelled discounted line printed a discount below the document's `discount_total`
  with nothing to add back — in the report whose subject is reconciliation. `SalesTaxCancelledLinesResponse` gained
  `discountTotal`, `SalesDiscountBucketResponse` gained `cancelledLineCount` and `cancelledDiscountTotal`, and the
  three statements gained the matching `FILTER (WHERE i.status = 'CANCELLED')` figures.
- **`totalAmount` carries no `rounding_adjustment`**, unlike the period cut's buckets, so on a rounded document it
  can differ from `sales_orders.total_amount`. The exact reconciliation this report pins is against `tax_total`
  and `discount_total`, never against the rounded total. Same shape as the sibling by item, and left as it is
  rather than papered over.

Evidence at this point: full API suite **1,217 classes / 5,453 tests / 0 failures / 0 skipped**, the last run on the
branch after `origin/main` was merged into it (`fix/sales-order-money-scale`, whose change reads the same money this
report groups);
`spotlessCheck` and `spotbugsMain` clean; all twenty `.github/scripts/tests/*.test.sh` suites green
(`odd-status-headers` 78/0, `odd-citations` 29/0); Angular full gate `npm run test:coverage:check` green at
**4,528 tests / 225 files**.

**L5** — The slice boundaries, recorded because the unit is larger than the ~400-line review budget and the
delivery shape is the maintainer's decision. Three commits, each one reviewable on its own: **slice 1** the API
(the five records, the three statements, the service method, the endpoint and the suite — the largest of the
three, because a report and the test that proves it are one unit of behaviour); **slice 2** the screen, its model,
its data call, the child route and the menu; **slice 3** this record and the `AGENTS.md` section. The split is by
what a reviewer has to hold in mind, not by line count: slice 1 is the money, slice 2 is what a person sees, and
slice 3 is what the next reader inherits.

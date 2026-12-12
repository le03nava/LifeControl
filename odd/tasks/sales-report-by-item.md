# Sales report by item — units, revenue, discount and margin per variant

Issue #1120. The second report of the family the period cut opened (#1117 → PRs #1118, #1119):
`GET /api/companies/{companyId}/sales-reports/by-item`, grouped by `(currency, store, variant)`, with the
cancelled lines of each bucket stated beside the money instead of silently in or out of it.

**Status**: implemented — the read-only endpoint over the money the schema already derives
(`sales_order_items`), the frozen cost the ledger already wrote (`stock_allocation`), and the three rulings the
period cut left open: a cancelled line is excluded and counted, the margin is the ledger's `COST_OF_SALES`
definition and nothing else, and the date axis is the document's. **Both slices exist** (`T1`–`T8`): the API and
the screen under `/reports/by-item` with its tests, and the `Reportes` menu offers both sales screens to the pair
the route admits. Nothing in the unit is open.
**Risk**: item 3 (shared contracts) — the endpoint lands in the existing `salesreport` package and adds no
migration, no column and no change to any table those reports read.

## Specs

`S1` — The endpoint and its shape.

> `GET /api/companies/{companyId}/sales-reports/by-item`: buckets per `(currency, store, variant)` over a date
> range, each with the quantity sold, the base, the discount, the tax and the total, and the margin where the
> ledger froze a cost — plus the cancelled lines of the same bucket, as their own figures.

`S2` — No migration and no new process seed.

> It joins the existing `salesreport` package, whose `activity_processes` row `V118__seed_salesreport_process.sql`
> already seeds, so it needs **no migration** and no new process seed.

`S3` — The inherited rules, not re-argued.

> - The money is **read as stored**, never recomputed from lines or payments.
> - **No currency is ever added to another**; the response carries one bucket set and one total per currency.
> - Only `COMPLETED` orders contribute; the other states are counted beside the totals.
> - Names come from the **snapshots**, never from a join to the catalog.
> - An **unknown cost is `null` plus a count**, never `0` — a zero cost would be a 100% margin that nobody
>   earned.
> - The company comes from the path, the gate is `lc-admin` / `lc-sales`, the package is `salesreport`, and the
>   service is `@Transactional(readOnly = true)` — load-bearing, not an optimisation: RLS is bound by the
>   transaction begin.

`S4` — A cancelled line is excluded from the money and counted beside it.

> The document's total is written from `enabled = true` lines with no `status` predicate
> (`SalesOrderItemRepository.java:44`), and cancelling a line writes only `status`
> (`SalesOrderService.java:1365`): the row keeps `enabled = true`, keeps its money, and the document is not
> recomputed. So `Σ lines = document total` holds **under the `enabled` predicate** and breaks under a `status`
> predicate. This report takes the `status` predicate — a cancelled line did not sell — and pays for it by naming
> the difference instead of hiding it: every bucket carries `cancelledLines` with `count`, `subtotal`,
> `taxTotal` and `totalAmount`. A cancelled line contributes to nothing else.

`S5` — The margin has one definition, and it already exists.

> Cost is the `COST_OF_SALES` posting over `stock_allocation`, which `AccountingReportService.java:205-234`
> already reads; this report reuses that definition instead of writing a third one that disagrees with
> `/accounting/gross-margin`. Per line the unit cost is the quantity-weighted mean over its allocations,
> `Σ(a.quantity * a.unit_cost) / Σ(a.quantity)`, because a single sale drains several layers
> (`stock_allocation` is `UNIQUE (out_movement_id, in_movement_id)`, `V60:193`). The join filters
> `movement_type = 'SALE'` and `reverses_movement_id IS NULL`, because `uq_movement_source` is not one movement
> per line: it is `(source_type, source_id, movement_type, store_location_id, write_seq)` (`V73:115-117`). An
> order that never completed has no allocations at all — stock is booked by the charge
> (`SalesOrderService.java:545-556`) — so the margin exists exactly where the money does, and nowhere else.

`S6` — The date axis is the document's.

> A line carries no sale date; `sales_order_items.created_at` is when the row was inserted, which is a different
> fact. The range filters `sales_orders.order_date` with the same half-open bounds the period cut uses
> (`SalesReportService.java:346-352`), and an inverted range is a 400 through the same exception.

`S7` — The reconciliation against the period cut is pinned by a test.

> The sum of the buckets, plus the cancelled figures, plus the document's `roundingAdjustment`, should land on
> the period cut's totals for the same range at the grain both reports share — `(currency, store)`. Documents
> written before `V80` are the declared exception, because the breakdown is forward-only there (`V80:29-46`). If
> the integration test cannot pin that identity, the remainder is **named in the response** instead of assumed
> away; a report that quietly disagrees with its sibling is worse than one that says by how much.

`S8` — Out of scope, deliberately.

> - Rolling up to **product** or **category**: the line names the *variant* in its snapshot, and going up needs a
>   join to the catalog, which the snapshot rule forbids. That is a decision about identity, not an unverified
>   chain — `product_variants.product_id` has been `NOT NULL REFERENCES products(id)` since `V1:400-402`.
> - Attribute analytics over `products.attributes`, and returns handling.
> - No change to `sales_orders`, `sales_order_items`, `sale_payment` or their migrations.

`S9` — The delivery is a chain of two slices, declared before the work starts.

> 1. the API — endpoint, DTOs, service, and its integration tests against real Postgres through
>    `AbstractPostgresIntegrationTest` (Testcontainers), plus a controller security test beside it;
> 2. the screen under `/reports` with its tests, the ODD record and the `AGENTS.md` section.

`S10` — The `/reports` gate gap it inherits, and has to close or accept.

> `/reports` is `lc-admin` only (`app.routes.ts:72-75`) while the report endpoints admit `lc-admin` **or**
> `lc-sales` (`SalesPeriodCutController.java:57`). The period cut record names that as the one follow-up it
> leaves (`L6`), and `reports.routes.ts:10-12` repeats it. A second screen under the same parent either closes
> `L6` or accepts the gap a second time — decided before slice 2, not during it.

## Tasks

| # | Task | Spec | Route | Commit |
| --- | --- | --- | --- | --- |
| T1 | Response DTOs: bucket with money, margin and `cancelledLines`; totals per currency; response envelope | S1 S3 S4 S5 | inline | slice 1 |
| T2 | `SalesReportService.byItem` over four statements, behind `@Transactional(readOnly = true)` and `verifyCompanyAccess` | S3 S4 S5 S6 | inline | slice 1 |
| T3 | `GET /sales-reports/by-item` in `SalesPeriodCutController` under `lc-admin`/`lc-sales` | S1 S2 | inline | slice 1 |
| T4 | Integration test on real Postgres: buckets, cancelled lines, margin with and without a cost, currency separation, inverted range, reconciliation against the period cut | S4 S5 S6 S7 | inline | slice 1 |
| T5 | Static gates (`spotlessCheck`, `spotbugsMain`) and the focused suite | — | inline | slice 1 |
| T6 | Screen under `/reports` with its tests | S1 S9 | subagent `gentle-ai-worker` | slice 2 |
| T7 | `/reports` gate: close `L6` or accept it a second time | S10 | subagent `gentle-ai-worker` | slice 2 |
| T8 | `AGENTS.md` section and the record's closing evidence | S9 | subagent `gentle-ai-worker` | slice 2 |

## Log

`L1` — The human's request, verbatim:

> puedes revisar el issue 1120

`L2` — The human's follow-up, verbatim:

> la 2

`L3` — The human's decision, verbatim:

> apruébalo y ejecutalo

`L4` — The issue body was rewritten before implementation, because the review against `origin/main`
(`19c8a0d2`) found three rulings missing and one premise wrong. The rewritten body is the spec quoted in `S1`–`S10`
and the human authorized executing it in `L3`. Recorded corrections: `stock_valuation.avg_unit_cost` is not a
cost per line and never feeds this report; the product roll-up is blocked by the snapshot rule, not by an
unverified catalog chain; and "about the size of #1117" is a chain of two PRs, not one unit (measured: 3,292
authored lines over 25 files in #1117).

`L5` — Evidence for `S4`, measured on this checkout rather than reasoned: `SalesOrderItemRepository.java:44`
filters `enabled = true` with no `status` predicate; `SalesOrderService.java:1365` writes only `status` on
cancel and does not recompute the document; the line-level money is derived from `list_price`, `quantity`,
`discount_applied` and `tax_rate` only (`V81:96`, `V90:59-62`), so a cancelled line keeps its amounts and stays
inside its document's total. That is why the two figures are reported apart.

`L6` — The approval was recorded on the issue on the human's explicit instruction (`L3`). `CONTRIBUTING.md` §1
states that approval is a human decision and not a label the author applies to their own request; here the
decision is the owner's and the label only records it, which is why it is written down instead of assumed.

`L7` — Slice 1 evidence, measured on this checkout. `spotlessApply` + `spotlessCheck` + `spotbugsMain` exit 0
(33 s, one executed task, `BUILD SUCCESSFUL`). `cleanTest test --tests '*SalesReportByItemIntegrationTest'`:
**13 tests, 0 failures, 0 errors**. Two runs were red before that, and both causes are recorded because they
are facts about the schema, not typos:

- Four expectations were written as if the line's tax were computed on the wrong base. `V81:171`/`V90:61` state
  `tax_amount = round((round(list_price * quantity, 4) - discount_applied) * tax_rate, 4)` and `V90:62` states
  `final_price = subtotal - discount_applied + tax_amount`, so a line of `2 × 30 − 5` at `IVA = 0.16` carries
  `8.8` of tax and `63.8` of total, not `8` and `58`. The expectations now quote the derived numbers, and no
  assertion was removed or relaxed.
- The two-currency case could not exist as first written: `sales_order_currency_from_company()` refuses a
  document whose `currency` is not the company's operating currency (`ERROR: sales order … states currency USD,
  and its company operates in MXN`). The case now moves `companies.currency` to `USD` before the second
  document (`operateIn`), which is the state `ADR-0002` decision 2 describes — the company's currency is
  editable and the document freezes it — and is exactly why the report keys its buckets by currency.

The full suite is not run here: `T5` declares the focused suite and the static gates, and `api-ci.yml` is what
runs `./gradlew test` over the module.

`L8` — The slice boundary, measured after the API slice landed: the API slice is **1,575 authored lines** in one commit
(four DTOs, `SalesReportService.byItem` and its helpers, the controller mapping, the 13-case suite, and this
record), well past the ~400-line review budget `CONTRIBUTING.md` §3 states. The boundary is the one `S9`
declared before the work started — the API and the screen — and it is not moved after the fact: the count is
written down here so the delivery shape is chosen against it and not against an assumption. Anything that
shrinks it has to be a real cut (the totals statement or the reconciliation case are their own candidates), not
a split invented to fit a number.

`L9` — The two decisions the human took on 2026-12-11, before slice 2 started, and what followed from them.

- **`S10`/`L6`: close the gap.** `/reports` stops being `lc-admin`-only. The pair lives in
  `SALES_REPORT_ROLES = [LC_ADMIN, LC_SALES]` (`core/security/roles.ts`) and the parent entry keeps the
  **client-role** shape (`roles` + `clientId`), because the realm-role `{ role: 'admin' }` form refuses every
  holder of the `lc-admin` client role. It is a new constant and not a reuse of `VARIANT_ROLES`: the value is the
  same and the meaning is not. The one child narrower than the gate is the audit trail, whose endpoint is
  `hasRole('lc-admin')`: a sales caller reaches the route and the read answers 403. That consequence is written in
  `app.routes.ts` and in `AGENTS.md` rather than left to be discovered.
- **Delivery: the chain after slice 2.** Nothing was pushed until the screen existed; the two slices are the two
  PRs, as in `#1117`/`#1118`/`#1119`.

Evidence for slice 2, measured in the worktree: `npm ci` (node_modules was absent), `npx prettier --write` over
 the eight touched files, `npm run lint` exit 0, `npx ng test --watch=false --include='src/features/reports/pages/by-item/**/*.spec.ts'`
**8 passed**, `--include='src/features/reports/**/*.spec.ts'` **43 passed** (5 files),
`--include='src/app/app.routes.spec.ts'` **15 passed**, `--include='src/core/security/roles.spec.ts'` **24 passed**.
The by-item spec was RED first against a template holding only the header, the filters and the two states —
6 failed / 2 passed — and GREEN after the table; the gate change was RED in `app.routes.spec.ts` (which pinned
`roles: ['lc-admin']`) until that one assertion was updated to the new pair, which is the edit `T7` owes.
Not run: the full `npm test` (the focused runs are what `T6` declares) and any e2e, which mocks its own API.

`L10` — Open, and deliberately not decided here: the `Reportes` menu entry in `core/layout/header/header.ts`
offers the sales cut to an admin only, and none offers `/reports/by-item`, so a `lc-sales` caller reaches both
screens by URL. The menu is a decision of its own in this tree, not a consequence of a route gate, and
`header.spec.ts` pins the current behaviour — so it is named as the next decision instead of changed under this
unit.

`L11` — The human decided on 2026-12-12 that the `Reportes` menu opens to sales, and the change landed on the
same branch. Entries `'10'` (`Reportes`) and `'13'` (`Corte de ventas`) now admit `lc-admin` and `lc-sales`, and
`'14'` (`Ventas por ítem`, `/reports/by-item`) is appended for the same pair. `Reportes` keeps **one** entry with
two destinations, because its default child is the audit trail and the audit trail is `hasRole('lc-admin')`:
`/reports` for an admin, `/reports/sales-cut` for a caller who cannot read it, since `/reports` would open a
screen whose read answers 403 — the same dead end the entry's own comment exists to prevent. Consequence worth
naming: for a `lc-sales` caller `Reportes` and `Corte de ventas` share a destination, which is redundant but not
wrong; re-pointing `Reportes` at `/reports/by-item` or renaming it for that caller is a product shape left open.
Evidence: `header.spec.ts` RED first (11 failed / 82 passed of 93, exactly the changed assertions), GREEN 93
passed; `npx ng test --watch=false --include='src/features/reports/**/*.spec.ts'` 43 passed;
`--include='src/app/app.routes.spec.ts'` 15 passed; `npm run lint` clean.

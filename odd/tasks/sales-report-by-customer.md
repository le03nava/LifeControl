# Sales report by customer, with counter sales as their own bucket

Issue #1122 — the fourth report of the family the period cut opened (#1117 → #1118/#1119, #1120 →
#1124/#1125, #1121 → #1128/#1129). Who buys, how much each one leaves, and whether the range's revenue is
new business or the same people coming back, with the counter sale kept apart because it is not a customer.

**Status**: implemented — T1–T7 are the read-only endpoint in the `salesreport` package, its screen, the
route and the record. Nothing is deferred: the issue names no open unknown, and the one fork the family
already resolved (`totals` as its own statement, never a fold) is inherited by reference.

**Created**: 2026-12-14 · **Risk**: item 2 — the unit adds an endpoint that reads one company's customers
and revenue, and it must never read another's; the guard is `@PreAuthorize` plus `TenantScopeFilter` stating
the path's company, and the failure mode is a report that looks clean because row-level security filtered
every row instead of failing. Items 1, 3, 4 and 6 do not apply: no schema change, no write to application
data (every public method is `@Transactional(readOnly = true)`), no migration (`V118` already seeds the
`SALESREPORT` process for this package), no existing contract modified, no concurrency. Item 5 does not
apply: no dependency, no CI, no deploy surface.

## Specs

**S1** — The family is inherited, not re-decided. Verbatim from #1122: *"The same list #1117 established:
money read as stored, no cross-currency totals, only `COMPLETED`, tenant from the path, `lc-admin` /
`lc-sales`, `salesreport` package, `@Transactional(readOnly = true)`."*

**S2** — One grouping, plus the counter-sale bucket. Verbatim: *"Buckets per `(currency, customer)` over a
date range with the order count, the total and the average ticket, plus the customer's **first** purchase
and their **last** purchase, and an explicit **counter-sale** bucket that is never folded into a
customer."*

**S3** — New versus returning is a boundary **outside** the range. Verbatim: *"New versus returning is
measured against the customer's first purchase **before the range**, not inside it: a customer whose only
purchase falls inside the range is new, and one whose first purchase predates it is returning — computing
it inside the range would call every customer new."*

**S4** — A null receiver is a fact, never a missing value, and no fake row stands in for it. Verbatim:
*"`sales_orders.customer_id` is nullable since `V105` and the seeded `'Cliente General'` was deleted on
purpose: a null is a fact about the sale — nobody to invoice, a counter sale — and not a missing value."*
and *"There is no fake customer row to lean on | `V105` deleted the seeded `'Cliente General'`; a null is
not a customer"*.

**S5** — Out of scope, verbatim: *"Any CRM surface, retention cohorts, loyalty, and exporting contact data
beyond what the customer entity already exposes. A counter-sale bucket is not a customer and is never
given a name."*

**S6** — The shape of the work, verbatim: *"One unit, and the smallest of the four: one grouping, one
comparison against a boundary outside the range, and no cost."*

**S7** — **Derived from the family, and named here because the issue does not name it.** This grouping is
over the **document** (`sales_orders`), like the period cut and unlike the by-item report, so the cancelled
line is not this report's question: a completed order's header already carries the money it stored, and
`ck_order_total` holds it. What the family does require of a header-level report is that `totals` is its
**own** statement and never a fold of the buckets, and that the sum of buckets plus the counter-sale bucket
reconciles with the period cut at the `(currency)` grain — both are pinned by test, not left to memory.

**S8** — **Derived from the family, and named here because the issue does not name it.** `firstPurchase` and
`lastPurchase` are facts about the **customer across all their completed orders**, not about the range:
they are the min and max `order_date` of that customer's `COMPLETED` orders inside the tenant, and the
"returning" test is `firstPurchase < rangeStart`. A customer whose only order is inside the range has
`firstPurchase = lastPurchase = that date` and is new.

## Contract

The JSON shape both slices build against, frozen here so the API and the screen cannot drift apart:

- `GET /api/companies/{companyId}/sales-reports/by-customer?from=&to=` — `lc-admin` / `lc-sales`, `@Transactional(readOnly = true)`.
- `SalesByCustomerResponse`: `companyId`, `from`, `to`, `buckets` (list), `counterSales` (list), `totals` (list).
- `SalesByCustomerBucketResponse` — one per `(currency, customer)`: `currency`, `customerId`, `customerName`,
  `orderCount`, `deletedOrderCount`, `totalAmount`, `averageTicket`, `firstPurchase` (date), `lastPurchase`
  (date), `returning` (boolean).
- `SalesByCustomerCounterSaleResponse` — one per `currency`: `currency`, `orderCount`, `deletedOrderCount`,
  `totalAmount`, `averageTicket`. No name, no id.
- `SalesByCustomerTotalsResponse` — one per `currency`, from its own statement: `currency`, `orderCount`,
  `deletedOrderCount`, `totalAmount`, `averageTicket`.

Semantics that the names do not carry on their own: `firstPurchase` and `lastPurchase` are the customer's
min and max `COMPLETED` `order_date` **across the whole tenant**, not inside the range (S8); `returning` is
`firstPurchase < from` and is `false` for every bucket when `from` is open, because the range then starts at
the beginning (S3, S8); `averageTicket` is `totalAmount / orderCount` at the schema's scale and `null` on zero
orders; `deletedOrderCount` counts the logically deleted orders among the included ones, exactly as the period
cut does, so the two reconcile (S7); the customer name is joined from `customers` because `sales_orders`
carries no name snapshot, and a disabled customer still resolves its name (S4).

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S1, S2, S8 | The customer grouping: one statement per `(currency, customer)` with order count, deleted count, total, average ticket, first and last purchase (from the lifetime aggregate, a second CTE) and the `returning` flag, plus the counter-sale bucket (`customer_id IS NULL`) queried inside the same statement and never folded into a customer row | `CUSTOMER_BUCKETS` + `COUNTER_SALES` in `SalesReportService`; `L3` |
| T2 | S1, S7 | The totals: their own statement at its own grain, never a fold of the buckets, over the same predicate | `CUSTOMER_TOTALS`; reconciliation cases in `SalesReportByCustomerIntegrationTest`; `L3` |
| T3 | S1 | The contract, the path and the gate: DTOs, an endpoint under `/api/companies/{companyId}/sales-reports/`, `@Transactional(readOnly = true)` on every public method, `lc-admin`/`lc-sales` | `SalesByCustomer*Response` records, `SalesPeriodCutController#getByCustomer`; `ActivityLogIntegrationTest` 8 / 0 |
| T4 | S2, S3, S4, S7, S8 | The suite: the new/returning boundary against the range, the counter-sale bucket, cross-currency, only `COMPLETED`, the reconciliation with the period cut, and the annotation that makes the numbers true | `salesreport.*` 52 tests / 0 failures (12 by-customer); `L4` |
| T5 | S1, S2 | The screen under `/reports/`, reading the endpoint, with `MoneyPipe`, the counter-sale row kept apart, and no figure while the read is pending | `pages/by-customer/sales-by-customer.{ts,html,scss}`; focused `ng test` 9 files / 175 tests; `L5` |
| T6 | S5 | The route and the menu entry for the roles the route admits | `reports.routes.ts` child `by-customer`; `header.ts` entry `'16'`; `header.spec.ts` pins; `L5` |
| T7 | S1 | The contracts this repo keeps in prose: `AGENTS.md`, and the documentation of the endpoint's limits | `AGENTS.md` section *Reporte de ventas por cliente*; this record |

## Log

**L1** — The human's request, verbatim: *"ok dale al 1122 apruebalo y ejecutalo"* (2026-12-14), after
*"hay issues pendientes de reportes?"* and the report naming #1122. That is the authorization: it applies
`status:approved` to #1122 and opens the unit.

**L2** — `status:approved` was applied to #1122 by direct maintainer instruction and the provenance is
commented on the issue, with the reason the repo already states for #1117/#1121: the decision is the
maintainer's, the label application is mechanical, and the comment exists so the label is not read as the
agent approving itself.

**L3** — T1–T3 written. Three statements over one predicate, all in the package's existing service:
`CUSTOMER_BUCKETS` (a `lifetime` CTE grouped by `customer_id` with **no** range predicate, joined into the
bucket so `firstPurchase`/`lastPurchase` are the customer's min/max completed `order_date::date` across the
tenant, `LEFT JOIN customers` for the name — `sales_orders` carries no name snapshot and `c.enabled` is not
filtered), `COUNTER_SALES` (`customer_id IS NULL`, one row per currency, no name and no id), and
`CUSTOMER_TOTALS` (its own `GROUP BY currency` over every completed order, never a fold). `returning` is
`firstPurchase < from`, with the resolved lower bound used so an open `from` makes everyone new. The four
records carry the field names frozen in `## Contract`. No migration: `V118` already seeds `SALESREPORT` for
the package, and `ActivityLogIntegrationTest` (8 tests / 0 failures) derives that process from the package
name rather than a list.

**L5** — T5–T7 written: the screen (`models/sales-by-customer.models.ts`, `data/sales-by-customer.service.ts`
with its spec, `pages/by-customer/sales-by-customer.{ts,html,scss,spec.ts}`), the `by-customer` child in
`reports.routes.ts` with no gate of its own, the menu entry `'16'` in `header.ts` gated `isAdmin() ||
isSalesRole()` after `/reports/tax-discount`, and the `AGENTS.md` section. The page states its two limits in
its own copy — a counter sale is a sale without a receiver and not a customer, and first/last purchase are
lifetime facts — prints the API's `returning` flag without recomputing it, and prints `—` for an unknown
average ticket. Verification in the worktree: `ng test --no-watch --include 'src/features/reports/**/*.spec.ts'
--include 'src/core/layout/header/**/*.spec.ts'` → **9 files / 175 tests passed**, `npm run lint` → *All files
pass linting*, `prettier --check` over the touched trees → *All matched files use Prettier code style*. The
worktree had no `node_modules`, so the anchor's was linked in (both at the same `package-lock`); nothing
installed, nothing tracked.

**L6** — One pre-existing red outside this unit, recorded rather than fixed: `npm run test:coverage:check` fails
on `src/features/public-invoicing/pages/ticket-invoice/ticket-invoice.spec.ts` (*offers the CFDI XML as a
download…*, `TypeError: handed.text is not a function`) on the local Node 24.22.0 against a `.nvmrc` of 24.15.0,
and reproduces on a pristine `HEAD` copy. With that one file excluded the full suite is 4,533 / 4,533 with the
threshold script green; the new files sit at 100% statements / 91.48% branches for the page.

**L7** — Delivery shape: **two slices, chained**, one commit each, the second on top of the first. Slice A is the
API — the service, the controller, the four records and the integration suite, 7 files, +1,367/−4. Slice B is
the screen, the route, the menu, `AGENTS.md` and this record, 13 files, +1,562/−21. Both are past the ~400-line
advisory budget, as the three siblings before them were, and the reason is the same in both: test code is
counted and it is the majority of each slice (1,018 lines in A, 572 in B, reviewed by its assertions).

admitted** (the `Risk: item 2` declaration was not at the start of a line or sentence in the launch text) and
the rule is not to retry an admission, so the item-2 evidence was measured here instead:

- `./gradlew test --tests "com.lifecontrol.api.salesreport.*"` → **52 tests / 0 failures** (by-customer 12,
  by-item 13, period cut 13, tax-and-discount 14), read from the surefire XML.
- **Mutation probe of the load-bearing annotation**: removing `@Transactional(readOnly = true)` from
  `byCustomer` and re-running the by-customer suite → **12 tests, 1 failed**, the failure being exactly
  `S1/Risk 2: outside an ambient transaction the service's own read-only transaction installs the tenant
  scope` (`SalesReportByCustomerIntegrationTest.java:718`). The annotation was restored from a byte copy and
  the diffstat returned to the same shape (`SalesReportService.java` +198, controller +38/-4).
- `./gradlew spotlessCheck spotbugsMain` → BUILD SUCCESSFUL.

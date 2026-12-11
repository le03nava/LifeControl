# ODD feature: sales-report-period-cut

**Repository**: LifeControl — `life-control-api` (`salesreport`, read-only), `life-control-app-angular` (`features/reports`), `odd/tasks/`
**Branch**: `feat/sales-report-period-cut` · **Worktree**: `~/workspace/LifeControl-worktrees/feat-sales-report-period-cut`
**Status**: implemented — the period cut is the branch's content: a read-only `GET /api/companies/{companyId}/sales-reports/period-cut` over the money the schema already derives (one bucket per currency and store, per-currency totals from their own statement, payments grouped by method and direction, and three anomalies surfaced instead of hidden), its `V118` activity-process seed, and the `/reports/sales-cut` screen. T1-T10 with nothing deferred inside this slice; the two things it deliberately leaves are separate units, named in `L3` and `L6` — the `/reports` route gate that keeps the screen admin-only while the endpoint admits `lc-sales`, and the shift bucket.
**Created**: 2026-12-11 · **Risk**: item 2 — the unit adds an endpoint that reads one company's money and must never read another's; the guard is `@PreAuthorize` plus `TenantScopeFilter` stating the path's company, and the failure mode is a report that looks clean because row-level security filtered every row instead of failing. Items 1, 3, 4, 5 and 6 do not apply: no schema change and no write to application data — the one migration is a data-only seed row for the activity-process vocabulary, which is the `V101` precedent — and no new role, no existing contract modified, no dependency.

## Problem

The tree can answer "what did the book post" and "what did each document earn", and it cannot answer the question every store asks at closing time: how much did we take in this period, on how many tickets, with how much discount and tax, and how did they pay. The rows that answer it have existed since `V83`; no reader aggregates them.

| Fact | Evidence |
| --- | --- |
| The only sales-side read models are the four accounting reports | `life-control-api/src/main/java/com/lifecontrol/api/accounting/controller/AccountingReportController.java` — `salesJournal` (`/sales-journal`), `trialBalance` (`/trial-balance`), `grossMarginByDocument` (`/gross-margin/documents`), `grossMarginByStore` (`/gross-margin/stores`) |
| None of them answers the cut: the journal reads accounts, and margin reads revenue against cost | same file, method javadocs |
| The payment row was created for exactly this report and never got one | `life-control-api/src/main/java/com/lifecontrol/api/salesorder/model/SalePayment.java:20-23` — "a column that `payment_method_id` cannot express mixed tender, change, a partial refund or **a drawer report per method**" |
| Payments are rows, so a mixed tender and its change are representable per method | `SalePayment.java` — `methodId`, `direction`, `amount`, `tenderedAmount`, `changeAmount`, `paidAt`, `actor` |
| The document states its own money parts, and the schema holds them coherent | `life-control-api/src/main/java/com/lifecontrol/api/salesorder/model/SalesOrder.java` — `subtotal`, `discountTotal`, `taxTotal`, `roundingAdjustment`, `totalAmount`; `ck_order_total` makes the four parts equal the total |
| Only a completed order took money | `life-control-api/src/main/java/com/lifecontrol/api/salesorder/model/SalesOrderState.java` — `PENDING` is "charged and awaiting the confirmation that closes it"; `COMPLETED` is "final, stock moved, payments recorded" |
| The reports screen surface is new: it holds one page | `life-control-app-angular/src/features/reports/pages/` — `activity-log-list` only |

## Specs

**S1** — The report exists as a read-only endpoint `GET /api/companies/{companyId}/sales-reports/period-cut`, gated with `hasAnyRole('lc-admin','lc-sales')` and nothing else — no new role — with the company taken from the path and never from a query parameter or a body. It returns the whole range in one response: no pagination, because the payload is a bucket per store and not a list of documents.

**S2** — The response is **one bucket per `(currency, store)`** for the range, plus **totals per currency**. Currencies are never added together: there is no exchange rate in this ecosystem, so a company trading in two currencies gets two totals and neither is derived from the other.

**S3** — The range is the **business date** `sales_orders.order_date`, with `from` inclusive from the first instant of that day and `to` inclusive through the last instant of that day, so a sale made at 23:59:59 belongs to its own period. An absent bound is an open end. An inverted range is a **400 that names both values**. An empty result is a **200 with no buckets**, never a 404.

**S4** — **Only `COMPLETED` contributes money.** Orders in `DRAFT`, `ACTIVE`, `PENDING` and `CANCELLED` are counted per state and reported beside the totals, so "0 sales" and "5 orders waiting for confirmation" never print the same report.

**S5** — The money per bucket is read **as the document stored it** — `subtotal`, `discountTotal`, `taxTotal`, `roundingAdjustment`, `totalAmount` — and never recomputed from lines or from payments. `orderCount` is the number of completed orders, and `averageTicket` is `totalAmount / orderCount`, **null when `orderCount` is 0**: a zero would read as a real empty ticket. A bucket exists only when it holds at least one completed order, so on the wire the null guard is unreachable by construction — the empty range is the shape it guards, and that shape emits **no bucket at all** rather than a zero nobody computed.

**S6** — **Payments are grouped by method and direction** inside each bucket, each group carrying its `amount`, its `tenderedAmount`, its `changeAmount` and its own count, so the drawer can be counted per method. A voided payment is **excluded and not subtracted**: the tree's rule already in force is that a payment is void iff a `sale_payment_void` row names it (`SalePaymentRepository.java:24-32`), and such a row is not money at all. A refund is a row with `direction = 'REFUND'` and is grouped and labelled as its own direction rather than folded into the charges, because a reader shown only a net number cannot tell a 500 day from a 1500 day with 1000 refunded.

**S7** — A payment whose order is **not** `COMPLETED` is **surfaced** — its count and amount per currency, separate from the buckets — and neither folded into the totals nor dropped. A cancelled order that already recorded money is a fact an operator has to see, and the append-only payment table means nothing else in the tree can correct it.

**S8** — A completed order that was logically deleted (`enabled = false`) **still counts**, and the count of those orders is surfaced per bucket. A deleted order did not un-take its money, and a drawer report that loses a row without saying so is a report that cannot be reconciled.

**S9** — The screen lives at `/reports/sales-cut` and has a date range and a store selector **over the stores the answer reports** — the API exposes no company-level store listing, so the options come from the buckets themselves rather than from a catalog. Every number it shows comes from the response: it never sums, never multiplies and never formats a currency of its own choosing — it renders each bucket with the `MoneyPipe` and **that bucket's** currency. While the response for the selected filters is not known, it renders no figure at all, and a failed read states the failure instead of an empty report.

**S10** — Each spec above is pinned by a test, and the tests that carry the weight are: the two edges of the range (a sale at 00:00 and a sale at 23:59:59 of `to`), the currency split (two currencies, no cross total), the state filter (`PENDING` money is not in the totals and is counted), the void exclusion, the payment on a non-completed order, the deleted order, and the empty range emitting **no bucket and no total**, which is the shape that makes a zero average ticket unrepresentable.

**Not covered, deliberately** — sales by item, by category or by customer; gross margin, which already exists at `/accounting/gross-margin/*` and is not rebuilt here; any CSV or PDF export; any chart; any scheduled or emailed report; any conversion between currencies; and any change to `sales_orders`, `sales_order_items`, `sale_payment` or their migrations.

## Wire contract

The one shape both halves read, so the screen and the endpoint cannot disagree about a name. Money is `BigDecimal` and therefore a JSON number, exactly like every other money field in this API; scale comes from the columns, which are `NUMERIC(19,4)`.

```json
{
  "companyId": "8f1c…",
  "from": "2026-12-01",
  "to": "2026-12-07",
  "buckets": [
    {
      "currency": "MXN",
      "storeId": "3a2e…",
      "storeName": "Centro",
      "orderCount": 128,
      "deletedOrderCount": 1,
      "subtotal": 12500.0000,
      "discountTotal": 250.0000,
      "taxTotal": 2000.0000,
      "roundingAdjustment": 0.0000,
      "totalAmount": 14250.0000,
      "averageTicket": 111.3281,
      "payments": [
        {
          "methodId": "b71d…",
          "methodName": "Efectivo",
          "direction": "CHARGE",
          "paymentCount": 100,
          "amount": 10000.0000,
          "tenderedAmount": 10500.0000,
          "changeAmount": 500.0000
        }
      ]
    }
  ],
  "totals": [
    {
      "currency": "MXN",
      "orderCount": 128,
      "deletedOrderCount": 1,
      "subtotal": 12500.0000,
      "discountTotal": 250.0000,
      "taxTotal": 2000.0000,
      "roundingAdjustment": 0.0000,
      "totalAmount": 14250.0000,
      "averageTicket": 111.3281
    }
  ],
  "ordersNotCompleted": [
    { "status": "PENDING", "count": 5 },
    { "status": "CANCELLED", "count": 2 }
  ],
  "paymentsWithoutCompletedOrder": [
    { "currency": "MXN", "paymentCount": 2, "amount": 300.0000 }
  ]
}
```

| Field | What it is, and why it is not something else |
| --- | --- |
| `buckets` | One per `(currency, store)`, ordered by currency and store name, with the store **left-joined** so a store whose catalog row is odd still shows its money instead of disappearing; `storeName` is nullable for that reason |
| `totals` | Its **own** statement grouping by currency, never a fold of `buckets` — the precedent is `AccountingReportService`'s separate count statement, and the reason here is that a bucket-level defect then shows as a disagreement instead of becoming the total |
| `averageTicket` | `totalAmount / orderCount` at the schema's scale; **`null` when `orderCount` is 0** |
| `deletedOrderCount` | Completed orders in the bucket with `enabled = false`; they are **inside** the money and counted here so the reader knows |
| `ordersNotCompleted` | Count per state over the range, `COMPLETED` excluded from the list since it is the money |
| `paymentsWithoutCompletedOrder` | Payments per currency whose order is not `COMPLETED`; outside every bucket, never added, never dropped |

## Recorded limits

Four things are true of this slice and are stated rather than discovered later by whoever reads the numbers.

| Limit | Why it is acceptable here |
| --- | --- |
| **`shift` is not a dimension.** The bucket is `(currency, store)` | `shifts` carries no `company_id` (`V1__baseline_schema.sql:448-459`) — it is reached through the store — so a shift bucket needs the store-to-shift chain and its own validation. It is a filter on these same numbers and gets its own unit rather than doubling every query here |
| **No `(company_id, order_date)` index exists.** The range rides `idx_so_order_date` and the tenant is filtered by the row policy | Adding an index is a schema change with its own risk and its own justification; this report does not need one at the sizes this tree has, and inventing it inside a read-only slice would be the tail wagging the dog. Named here so the next reader measures instead of guessing |
| **Refunds have no writer today.** `SalePayment.charge` writes `CHARGE` only | The schema admits `REFUND` and the grouping already carries `direction`, so the report is correct the day the writer exists and makes no claim that it does today |
| **The money comes from `sales_orders`, never from `sales_order_items`** | The document's parts are held coherent by `ck_order_total`, so they are one authority; the line is report #2's subject and reading it here would be a second, disagreeing definition |

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | this record | Write this record: the problem, the specs and the task list | this record |
| T2 | S1, S3 | Range validation and the endpoint skeleton: the inverted-range 400 with both values, the tenant from the path, and the data-only seed of the `SALESREPORT` activity process the new controller package derives | `V118__seed_salesreport_process.sql`, this record |
| T3 | S2, S4, S5, S8 | The bucket query: one group by `(currency, store)` over completed orders, the money parts as stored, the per-state counts, the deleted count | `SalesReportService` — `BUCKETS` and `TOTALS` |
| T4 | S6, S7 | The payment queries: groups by method and direction with tender and change, the void exclusion, and the payments whose order is not completed | `SalesReportService` — `BUCKET_PAYMENTS` and `UNPLACED_PAYMENTS` |
| T5 | S2, S9 | The response contract: buckets, totals per currency, and the counts beside them, with the money as `BigDecimal` JSON numbers at the schema's scale | the six `salesreport/dto` records |
| T6 | S10 | The API tests, one per spec, on a real Postgres with the migrations, so `ck_order_total` and the payment tables are the ones production has | `SalesReportPeriodCutIntegrationTest`, 13 tests |
| T7 | S9 | The screen: the child route in `reports.routes.ts`, the data service and models beside the activity log's, a store and range filter, the money rendered only from the response, and the `Reportes → Corte de ventas` entry whose count `header.spec.ts` pins | `features/reports/pages/sales-cut/`, `data/sales-report.service.ts` |
| T8 | S10 | The screen's tests: the mocked service, the empty range, the two currencies, the error state, and the `header.spec.ts` entry count | `sales-cut.spec.ts` 16, `sales-report.service.spec.ts` 5 |
| T9 | S1 | Documentation: the endpoint's springdoc help text and the `AGENTS.md` section that describes the report | `AGENTS.md` § «Corte de ventas por período» |
| T10 | this record | Rewrite this record's header, task evidence and log with what the branch actually contains | this record |

**A new `@RestController` package needs a seed row, and it is a step, not a memory.** `ProcessNameResolver` derives
the process from the package segment after `com.lifecontrol.api.`, and `ActivityLogService` discards an entry whose
process has no `activity_processes` row with only a `WARN` — indistinguishable from one that was never produced. The
`--tests` run of a new package cannot see it, because that run never loads the guard; the full suite can. So the
migration is part of the task that creates the package (`T2` here), never a follow-up: seven units have now learned
this the same way (`V4`, `V16`, `V27`, `V78`, `V91`, `V101`, `V118`).

**Slices, and the shape it ships in.** The unit is **3,297 authored changed lines**, which is not a ~400-line review slice, so it is published as a **chain of two pull requests**: the API first — `feat(api): add the sales period cut report`, the endpoint with its tests and the `V118` seed, which is independently shippable and unblocks any consumer — and then the screen with this record and the `AGENTS.md` section. The record ships in the **closing** pull request and its header is final there, which is why it is not in the first one: a status describing a screen that had not landed yet is exactly the header `references/feature-records.md` rule 4 forbids, and repairing it afterwards is the follow-up pull request the same rule bans.

## Log

**L1** — «quiero generar un reporte de ventas que tipo de reporte y con que informacion me recomiendas?»

**L2** — The answer offered four reports in priority order and asked which one to start with; the human chose the first: «Corte de ventas por período y forma de pago», described as "Total, tickets, ticket promedio, descuentos, impuesto y cobro por método, por tienda/turno. Es el que el esquema ya anticipó y el de mayor uso diario."

**L3** — Decisions taken here and not delegated, each with the reason: the endpoint lives in a new `salesreport` package rather than in `accounting`, because that controller is documented as read models over the derived book and this report does not read the book; the answer is one response with no pagination, because a bucket per store is not a document list and the existing `unknownCostDocuments` pattern is the reason a range total must never be folded out of a page; and `shift` is **not** a dimension of this slice, so the bucket is `(currency, store)` — the shift breakdown is a filter on the same numbers and waits for its own unit rather than doubling every query here.

**L4** — The new controller package derives the activity process `SALESREPORT` through `ProcessNameResolver`, and `activity_processes` has no row for it, so `ActivityLogIntegrationTest`'s seed-coverage guard — which discovers the production `@RestController` packages instead of listing them — goes red and the controller's entries would be discarded with only a `WARN`. The fix is `V118__seed_salesreport_process.sql`: a data-only, idempotent `INSERT … WHERE NOT EXISTS` on the natural key, in the shape `V101` used for `ACCOUNTING`, which shipped for this exact gap. It is recorded here because it is the one migration this branch carries, and because a reader who finds a migration in a unit whose record says "read-only" deserves the reason beside it. The six seeds before it are `V4`, `V16`, `V27`, `V78`, `V91` and `V101`; this is the seventh time the same guard caught the same omission, which is why the paragraph under the task list makes it a step of the task that creates the package. Note what the focused run could not see: `--tests 'com.lifecontrol.api.salesreport.*'` was green both before and after, because that run never loads the guard — only the full suite does.

**L5** — Also recorded from the build: the money travels as `BigDecimal` JSON numbers, not strings, because that is what every other money field in this API does and the wire contract says so; the buckets and the per-currency totals are **two** statements while payments and state counts take three more, each because its group key differs; and the integration fixtures seed the tenant's chart of accounts through the production `StarterAccountingCatalogApplier`, because `V100`'s poster refuses a `COMPLETED` transition and every `sale_payment` insert for a tenant with no revenue rule. That last one is a fixture requirement and not a product change: the report reads no accounting code.

**L6** — Four screen decisions, each forced by something already in the tree rather than chosen freely, and each named here instead of being discovered by whoever opens the file next. **The menu entry is flat** (`id 13`, `Reportes` untouched) because `header.html` is outside this unit's surfaces and three existing assertions pin zero submenu triggers — a submenu would have meant rewriting assertions that exist to catch exactly that. **The screen is admin-only while the endpoint admits `lc-sales`**: the `/reports` parent gate in `app.routes.ts` is `LC_ADMIN`, and widening it changes the gate for the activity log too, which is a permissions decision and not a side effect of adding a report; the gap is real and is the one follow-up this slice leaves. **The store selector filters the answer's own buckets**, because the only reachable store catalog is nested company→country→region→zone→store and this report takes no store parameter — the buckets are the report's authority on which stores took money, and a `storeName` of `null` is named by its id rather than invented. **An inverted range is not validated on the screen**: the request goes out and the endpoint's 400 becomes the error state, so no client rule can drift from S3. The `core.hooksPath` value moved to `life-control-app-angular/.husky/_` when `npm install` ran its `prepare` hook in the worktree; `AGENTS.md` documents that value as equivalent to `.githooks` — same anchor guard, same formatting — so it is reported and not "fixed".

**L7** — Independent verification returned S1-S10 met with five advisories, and three of them changed the branch. The blocker was self-inflicted: this record sat with no `**Status**:` paragraph while the work was in flight, and `odd-status-headers.test.sh` — which runs in the `guard` job that has no `paths:` filter, so it runs on every PR — failed on it (`77 passed, 1 failed`). The lesson is the one `references/feature-records.md` rule 6 exists for: a record created before its work must still open with a legal verdict, because the guard does not wait for the branch to be finished. Second: `tenderedAmount` and `changeAmount` were typed `number` in the Angular model while the API sends `null` for a group that counted no cash — no wrong figure was printed (`MoneyPipe` renders `null` empty) but the type was narrower than the wire, and is now `number | null`.

Third, and the reason the risk line says item 2: the test net could not see its own subject. Every case ran inside the test's transaction with the tenant stated by hand, so **deleting `@Transactional(readOnly = true)` from `periodCut` left the whole class green** — and that annotation is what makes `TenantScopeJpaTransactionManager#doBegin` call `set_tenant_scope`, so without it the policies filter every row and the report prints a clean, empty period (`ADR-0008` decision 9). The gap is closed by a case that runs `NOT_SUPPORTED` against a **committed** tenant holding only the `TenantScope` thread-local, and the discrimination was proved rather than asserted: with the annotation removed it failed with `Expecting actual: [] to contain exactly …`, and with it restored it passed. The second case seeds two tenants and asserts the other one's stores, order counts, amounts, payment methods and unplaced payments appear nowhere in the answer — with its own limitation stated in its javadoc, that under the policy the two predicates are locked together, so the reverse direction (asking for A while the transaction states B) is where `company_id` carries the weight alone. The committing case is the only fixture in the class that is not rolled back, which is why its teardown is exhaustive by table list and runs even when the case fails.

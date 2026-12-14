# Sales period cut by shift

Issue #1131 — the fifth report of the family the period cut opened (#1117 → #1118/#1119, #1120 →
#1124/#1125, #1121 → #1128/#1129, #1122 → #1133/#1134). The same cut the store bucket already answers, at the
grain the store bucket cannot see: one bucket per `(currency, store, shift)`, the documents with no shift
stated beside it, and the documents whose shift belongs to another store named instead of dropped.

**Status**: implemented — T1–T6 are the read-only endpoint in the `salesreport` package and the record. Nothing
is deferred: the issue names no open unknown, and the two forks the family already resolved (`totals` as its
own statement, never a fold; `@Transactional(readOnly = true)` on every public method) are inherited by
reference.

**Created**: 2026-12-14 · **Risk**: item 2 — the unit adds an endpoint that reads one company's shifts and
revenue, and it must never read another's; the guard is `@PreAuthorize` plus `TenantScopeFilter` stating the
path's company, and the failure mode is a report that looks clean because row-level security filtered every
row instead of failing. Items 1, 3, 4 and 6 do not apply: no schema change, no write to application data
(every public method is `@Transactional(readOnly = true)`), no migration (`V118` already seeds the
`SALESREPORT` process for this package), no existing contract modified, no concurrency. Item 5 does not
apply: no dependency, no CI, no deploy surface.

## Specs

**S1** — The family is inherited, not re-decided. Verbatim from #1131: *"The cut can answer per shift within
the same range and on the same predicate — a bucket per `(currency, store, shift)` with the same money
columns it already carries, plus a stated count of documents with no shift."*

**S2** — A sale in a shift of its own store lands in that bucket, and the money agrees with the store bucket.
Verbatim: *"A sale whose `shift_id` names an open shift of its own store lands in that shift's bucket, with
`shiftId` and the shift's `openedAt`, and the bucket's money equals the same sale's contribution to the
existing `(currency, store)` bucket."*

**S3** — The shift is its id and its `opened_at`; `user_id` is presentation, never the key. Verbatim: *"The
shift is identified by its id and its `opened_at`, because `shifts` has no name column; `user_id` names who
opened it and is presentation, never the key."*

**S4** — A document with no shift is a count, never a bucket. Verbatim: *"A sale with `shift_id = NULL` is
counted in `ordersWithoutShift` and is in no shift bucket; it is never reported as a bucket with a null shift
that reads like a value."*

**S5** — A shift of another store is stated apart, never folded. Verbatim: *"A `shift_id` naming a shift of a
different store leaves the sale out of both stores' shift buckets and is named in the answer instead of being
dropped."* and *"A document whose shift belongs to another store is refused or stated apart, never silently
folded into the bucket it does not belong to."*

**S6** — The existing responses are untouched, and the new grouping is its own statement. Verbatim: *"The
existing response is unchanged for a caller that does not ask for the dimension: the two sibling paths and
their payloads stay byte-identical, and the new grouping is its own statement rather than a fold of the store
buckets."*

**S7** — The annotation, the tenant gate and the second tenant's shifts. Verbatim: *"Removing the
`@Transactional(readOnly = true)` annotation fails exactly one test case; a caller of another company gets
403, and a second tenant's shifts never appear."*

**S8** — No cross-currency sum, and an empty range is a 200 with no buckets. Verbatim: *"Two currencies are
never summed, and an empty range is a 200 with no buckets."*

**S9** — The non-goals are the boundary of the slice. Verbatim: *"Shift CRUD, opening or closing a shift,
per-cashier performance, tips, cash-drawer counts, and any change to the by-item or tax-and-discount reports.
No new index until a measurement asks for one."*

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S1, S2, S3, S4, S5 | The shift grouping: one statement per `(currency, store, shift)` with the cut's money columns plus `shiftId` and the shift's `openedAt`, the documents with no shift counted in `ordersWithoutShift`, and the documents whose shift belongs to another store named in their own list | `SHIFT_BUCKETS`, `SHIFT_UNASSIGNED`, `SHIFT_MISPLACED_ORDERS` in `SalesReportService`; `L3` |
| T2 | S1, S6, S8 | The totals and the empty range: one total per currency from its own statement, no cross-currency sum, 200 with no buckets on an empty range | the cut's `TOTALS` reused verbatim; `theStoreCutIsUntouchedAndTheShiftGrainReconcilesWithIt` in `SalesReportShiftCutIntegrationTest`; `L3` |
| T3 | S1, S7 | The contract, the path and the gate: the response records, a sibling endpoint under `/api/companies/{companyId}/sales-reports/`, `@Transactional(readOnly = true)`, `lc-admin`/`lc-sales` | `SalesShiftCutBucketResponse`, `SalesShiftCutUnassignedResponse`, `SalesShiftCutMisplacedOrderResponse`, `SalesShiftCutResponse`; `SalesPeriodCutController#getPeriodCutByShift`; no migration — `V118` already seeds `SALESREPORT` for the package |
| T4 | S1, S2, S3, S4, S5, S6, S7, S8 | The suite: the shift bucket's money equals the store bucket's contribution, the null shift count, the foreign-store shift named apart, tenant isolation and the annotation that makes the numbers true | `SalesReportShiftCutIntegrationTest` 10 tests / 0 failures; removing `@Transactional(readOnly = true)` from `shiftCut` fails exactly 1 case (measured); `L4` |
| T5 | S6, S9 | The existing cut is untouched: `/period-cut` and its payload byte-identical, no new index, no change to the sibling reports | `theStoreCutIsUntouchedAndTheShiftGrainReconcilesWithIt` asserts the store cut's payload and the absence of `shiftId`/`openedAt`/`ordersWithoutShift` on it; no migration in the diff |
| T6 | S1 | The contracts this repo keeps in prose: `AGENTS.md` section for the endpoint and its limits | `AGENTS.md` § *Corte de ventas por turno (`/sales-reports/period-cut-by-shift`)*; this record |

## Log

**L1** — The human's request, verbatim: *"ok dale a 1131 aprueba el issue"* (2026-12-14), after the report of
the six open issues named #1131. That is the authorization: it applies `status:approved` to #1131 and opens
the unit.

**L2** — `status:approved` applied to #1131 by direct maintainer instruction, then read back from the issue
(`labels: enhancement, status:approved`).

**L3** — T1–T3 written, and the four decisions the issue left to the slice. (a) **A sibling path, not a mode**:
`GET /api/companies/{companyId}/sales-reports/period-cut-by-shift`, because `S6` asks the existing response to stay
unchanged for a caller that does not ask for the dimension and a query parameter would change the payload contract
of an endpoint three other reports reconcile against. (b) **The shift joins through the document's own store**:
`shifts` carries no `company_id` (`V1:448-458`) and no policy of its own (`V53:108-144`), so
`sh.company_store_id = o.company_store_id` is what makes a shift belong to this store and this company at once —
and the tenant enters only through the armed `sales_orders`. (c) **`shifts.status` and `shifts.enabled` are not
filtered**: closing a shift is the moment its takings are read, so a closed shift must report them, and a disabled
one is counted the way a logically deleted document is. (d) **`totals` is the cut's own `TOTALS` verbatim**, one
total per currency from its own statement; `ordersWithoutShift` carries its `totalAmount` so
`Σ buckets + ordersWithoutShift + misplacedShiftOrders = totals` is an identity the suite fixes instead of a
remainder with no owner. Payments are not broken down per shift: the bucket carries the money columns the issue
names, and a method split per shift is a separate question.

**L4** — T4 written and measured. `SalesReportShiftCutIntegrationTest`: 10 tests, 0 failures, against real
PostgreSQL with the shipped migrations. The S7 mutation was run for real — with `@Transactional(readOnly = true)`
deleted from `shiftCut`, the suite reported *10 tests completed, 1 failed*, and the one failure is
`theAnnotationIsWhatPutsTheTenantScopeInTheSession`; the annotation was restored and the file diff checked.

**L5** — T5 and T6 closed and the gates run on the formatted tree: `./gradlew spotlessCheck spotbugsMain` →
BUILD SUCCESSFUL (after `spotlessApply` reformatted `SalesPeriodCutController.java` and the new suite);
`./gradlew test --tests 'com.lifecontrol.api.salesreport.*'` → BUILD SUCCESSFUL; the shift suite re-run after
formatting → BUILD SUCCESSFUL, 10 tests. The record's own two suites: `odd-status-headers.test.sh` 78 passed /
0 failed (226 records), `odd-citations.test.sh` 29 passed / 0 failed (226 records, 1492 citations). No migration
and no new index are in the diff.

**L6** — The work is two commits on `feat/sales-period-cut-by-shift`, and the boundary is here because the branch
is past the ~400-line slice: slice one carries the endpoint — the four response records, `SalesReportService`'s
three statements plus the reused `TOTALS`, the controller path, the `AGENTS.md` section and this record (497
authored lines); slice two carries the suite alone (`SalesReportShiftCutIntegrationTest`, 865 lines). No commit
id is recorded here: the record proves provenance by content (rule 8), and the branch commit is derived with
`git log` when the pull request is opened.

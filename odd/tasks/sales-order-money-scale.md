# ODD feature: sales-order-money-scale

**Repository**: LifeControl — `life-control-api` (`salesorder`)
**Branch**: `fix/sales-order-money-scale`, fast-forwarded to `origin/main @ 8c0d1e0b` before the gate
**Status**: implemented — issue #1123: the API served the same stored sales-order money at a different scale on each path (`108.0000` from the item write, `108.00` from the charge, `108.0` from the read that followed), so a client that serializes, caches, compares with `equals` or formats from `scale()` held three documents where the database holds one. What it owes: nothing — every response path now serves the money at the schema's four decimals, and the sum that closes a sale still compares with `compareTo`. What it deliberately leaves: the `DRAFT`-of-a-create-response statement the issue names as a separate `docs` unit, and any change to what a caller may send.
**Created**: 2026-12-12 · **Risk**: item 3 — the diff widens the served scale of every `NUMERIC(19,4)` field of a sales-order response, and `SalesOrderItemResponse.quantity` is not money at all and is not a field the issue names: a consumer that compares or displays it exactly now receives four decimals. The scale change the issue asks for is not a risk it introduces; the quantity field is, so the unit is verified independently (`gentle-ai-verify`) instead of being called safe.

## Objective

Make every read path serve the same stored money as the same `BigDecimal`, at the scale the schema states, so a client can compare and format it without a scale guard of its own.

## Problem — measured, not assumed

| Fact | Evidence |
| --- | --- |
| The stored money is four decimals | `V80__sales_orders_money_breakdown.sql:179-188` — `sales_orders` and `sales_order_items` at `NUMERIC(19,4)`; `docs/adr/0002-money-first-class.md:66`, `:82` |
| The same document, one session, three answers | issue #1123: `POST …/items` → `108.0000`, `PATCH …/charge` → `108.00`, `GET …/{id}` → `108.0`, read by the Android cart on the dev stack on 2026-12-10 (`odd/tasks/android-pos-cart.md` `L9`) |
| The service already pays for the difference | `SalesOrderService.requirePaymentsCoverTheTotalExactly` is written in `compareTo` form *because* request and column state the same money at different scales |
| The writer that leaves the response at two decimals | `recomputeBreakdown` states the document's total at the currency's **minor units** — two for `MXN` — while the three parts it reads from the aggregate already sit at `MONEY_SCALE` |

## Specs

Quoted from issue #1123, verbatim.

**S1** — "A test creates a document, adds a line, charges it, and asserts that `subtotal`, `discountTotal`, `taxTotal`, `roundingAdjustment` and `totalAmount` of the `PATCH …/charge` response are `equals()` — not `compareTo()` — to the same fields of the following `GET`."

**S2** — "The same test asserts `scale() == 4` on those five fields, and on `subtotal`, `taxAmount` and `finalPrice` of the line response."

**S3** — "Closing the total keeps working: a charge of `108` against a document whose total is `108.0000` is still accepted, and the comparison stays `compareTo`. With `equals` a client sending `108` would be refused by a document that costs exactly that — the failure the current form exists to avoid (`SalesOrderService.java:690-692`)."

**S4** — "`cd life-control-api && ./gradlew test` and `./gradlew spotlessCheck spotbugsMain` are `BUILD SUCCESSFUL`."

And the outcome it states: "Every read path serves the five document parts and the three line parts of the same stored row at the schema's scale, so a client can compare and format them without a scale guard of its own."

## Decisions

**D1 — one boundary function, applied in the three mappers.** `servedMoney` is called from `toResponse`, `toItemResponse` and `toPaymentResponse`, which are the only three places a sales-order response is built (`SalesOrderService.java:1650`, `:1692`, `:1731`), and all five return sites plus the item and payment paths go through them. A per-call-site normalization is the defect this unit closes: the path that forgets is the one that answers a different scale.

**D2 — widening, not rounding.** `setScale(MONEY_SCALE, HALF_UP)`. A `NUMERIC(19,4)` column cannot hold a fifth decimal, so serving at four widens every value read from a row and rounds nothing it could have kept. The rounding mode covers the one case that is not a column: a request field the caller states with more decimals than the column stores, which the column would have rounded exactly this way.

**D3 — the served scale widens for `quantity` too, and that is stated rather than hidden.** `SalesOrderItemResponse.quantity` is `NUMERIC(19,4)` and not money, and no acceptance criterion names it — it is the one contract widening this unit introduces beyond the issue, it is why the risk line says item 3, and it is verified independently. The alternative — leaving one `NUMERIC(19,4)` field at whatever scale the instance carried — reproduces the same two-scales-for-one-row defect one field over.

## Tasks

| ID | Specs | What | Depends on | Route | Commit |
| --- | --- | --- | --- | --- | --- |
| T1 | S1-S3 | `servedMoney` plus the three mappers | — | inline | `fix(salesorder)` |
| T2 | S2 | The scale tests: document parts, line parts, payment rows | T1 | inline | `fix(salesorder)` |
| T3 | S1, S3 | The charge-then-read `equals` case and the `108`-against-`108.0000` acceptance, each proven RED before GREEN | T1 | `gentle-ai-worker` | `fix(salesorder)` |
| T4 | S4 | `./gradlew test spotlessCheck spotbugsMain` | T1, T2, T3 | parent | `fix(salesorder)` |

## Log

**L1** — the operator's request, verbatim: «si dale al 1123».

**L2** — 2026-12-12: the branch arrived with the production change and three scale tests uncommitted, and three commits behind `origin/main`; it was fast-forwarded to `8c0d1e0b` before anything else so the gate measures this unit and not a stale base.

**L3** — `T3` was delegated because the remaining criteria need the charge path's stubs, which are dense. The worker proved both cases RED twice rather than only green: against the pre-fix service (5 failures in the class, the two new ones among them) and against a `compareTo → equals` mutation of `requirePaymentsCoverTheTotalExactly`, where criterion 3 failed with the refusal the criterion predicts (`payments add up to 108, and the document's total is 108.0000`). One fixture choice is recorded because a reader will ask: with `MXN` the total is stated at two minor units by `recomputeBreakdown`, so a stored total of `108.0000` needs a currency whose minor units equal the column's scale — the case says so inline, and the assertion it carries (`isNotEqualTo(new BigDecimal("108.0000"))` on the stored payment) is what makes the acceptance provably `compareTo`'s and not `equals`'s.

**L4** — 2026-12-12, the gate: `./gradlew spotlessApply` formatted the `T3` file (Palantir), and then `./gradlew test spotlessCheck spotbugsMain` finished `BUILD SUCCESSFUL` — the whole module, not a focused class.

**L5** — Delivery shape: **one pull request, two commits** — `fix(salesorder)` with the boundary function, its tests and the `AGENTS.md` section, then this record. The unit is 451 authored lines, past the advisory ~400, and it still ships as one review because `CONTRIBUTING.md` §3 states that slices are commits inside one pull request and a chain is for units independent of each other: the rule and the three assertions the issue names cannot be split, and most of the count is the suite that proves it.

**L6** — Independent verification: S1-S4 **met**, no blocker, and it changed the branch once. The finding worth recording is that the charge→read case stubs the document and the line, so it never exercises `createSalesOrder` or `addSalesOrderItem`: the item **write** mapper had no assertion of its own, which is one of the three paths the issue's table names. The verifier supplied the case, proved it RED at `8c0d1e0b` and GREEN on the branch, and it now sits beside `addSalesOrderItem_Success` asserting all six `NUMERIC(19,4)` fields of a written line — `quantity` included, which is the item-3 field. Its RED evidence also settled the one question the branch could not answer from a green run: `isEqualTo` on `BigDecimal` is scale-sensitive, so all five scale cases fail at baseline. Two advisories were not acted on and are stated rather than fixed: `SalesOrderItemRequest` carries `@DecimalMin` but no `@Digits`, so a caller may state five decimals and be served the four the column keeps (pre-existing, and the column would round identically); and the two GET-only scale cases overlap the charge→read one at the assertion level, which is deliberate — they pin the read path without the charge stubs.

# ODD feature: public-invoicing-page

**Repository**: LifeControl — `life-control-api` (an unauthenticated ticket surface and a claim-scoped stamping entry) and `life-control-app-angular` (the page at `/factura/:companyId/:token`) · `odd/tasks/`
**Worktree**: `~/workspace/LifeControl-worktrees/feat-public-invoicing-page`, branch `feat/public-invoicing-page`, cut from `origin/main` @ `e086002d`
**Issue**: #1078 (`enhancement`, `status:approved`)
**Status**: implemented — this record specifies `T4b` of `odd/tasks/sale-receiver-at-issue.md`, and all three of its slices exist: the public read (`T1`, in `main` as PR #1079), the claim-scoped stamping entry (`T2`, in `main` as PR #1080) and the page (`T3`) at `/factura/:companyId/:claimToken`, which is this record's third pull request. Nothing of this unit remains. The cut-off window (`T5`), the monthly global invoice (`T6`) and the takedown (`T7`) are not this unit and stay `deferred` in the parent record.
**Created**: 2026-12-03 · **Risk**: items 1, 2 and 3. Item 1 because the unit stamps a CFDI — an irreversible document with the authority — from a request that carries no session. Item 2 because it opens an unauthenticated path into a tenant-armed schema (`sales_orders` armed by `V65`, `fiscal_document*` by `V108:218-220`), where the tenant comes from the path and nothing else. Item 3 because `T3` changes the application shell and the routing table, which every other screen renders through. All three answer with refusals before the first write, never with a cleanup after it, and each was verified independently.

## Objective

Make the URL the printed ticket already encodes open something. A customer holding a `Completed` counter sale's ticket reaches `/factura/{companyId}/{claimToken}`, reads what was bought without line items, declares the five fiscal facts of the receiver, and receives a stamped CFDI — with no key to a session, no store scope, and no way to name a customer that is not theirs.

## Problem — measured in the tree, not inferred from `T4b`'s row

| Fact | Evidence |
| --- | --- |
| The ticket's QR already points at a page that does not exist | `TicketProperties.java:76-79` builds `publicBaseUrl + "/factura/" + companyId + "/" + claimToken`; `app.routes.ts` has no `factura` route, so the QR opens the `**` → `NotFound` |
| The token exists and is indexed, and nothing looks a sale up by it | `V116__sales_order_claim_token.sql` (`VARCHAR(43)`, `uq_sales_orders_company_claim_token` partial unique); `SalesOrderRepository` has `findByIdForUpdate`, `findByOrderNumber`, `findByCustomerId`, `findByShiftId` — no `claimToken` finder |
| The issue path cannot serve an anonymous caller as written | `FiscalDocumentStamper.java:243` → `FiscalDocumentStoreScope.java:110-125` → `CurrentUserContext.java:388-391` denies with 403; `FiscalDocumentSnapshotWriter.java:901-909` throws `IllegalStateException` for `issued_by NOT NULL` (`V108:74`) when no `sub`/`preferred_username` claim exists |
| The rate limiter would give the public path no quota at all | `RateLimitFilter.java:83-91` — `shouldNotFilter` returns non-skip only for `/api/users-admin/**`, so any other path falls through unlimited, headers and all |
| A scope from a request-supplied company id is already a shipped shape | `TenantScope.java:148-150` `with(UUID, Supplier)`, installed at the transaction boundary by `TenantScopeJpaTransactionManager.java:48` (`set_tenant_scope`); precedents `CompanyService.java:202`, `FiscalCancellationPass.java:92`, `AccessProvisioningWorker.java:263` |
| The public path shape is already the one the parent record declared | `odd/tasks/sale-receiver-at-issue.md:78` (`T4b`) and `:137` (`L8`) |

## Specs

Quoted verbatim. The Spanish is the requester's own, typos included, and is not rewritten.

- **S1** — "para que los clientes puedan facturar en linea con su ticket antes del corte del mes" (`odd/tasks/sale-receiver-at-issue.md:37`, `S5` of that record).
- **S2** — "Las dos cosas" — who stamps a counter sale: the operator at the counter **and** the customer online (`sale-receiver-at-issue.md`, the requester's three decisions).
- **S3** — "Factura global al cerrar el mes" — what happens to a ticket nobody claimed before the cut-off. `T6`, not this unit.
- **S4** — "The unauthenticated surface a customer reaches with that token: read the minimal summary and issue the document. The tenant comes from the **path** (`/api/public/companies/{companyId}/tickets/{token}`), so the service opens its own s…" (`sale-receiver-at-issue.md:78`).
- **S5** — "a 256-bit secret, a public summary that carries **no line items** and the rate limiter over the path" (`sale-receiver-at-issue.md:137`, `L8`).
- **S6** — the receiver's shape, the option the requester selected in this session and quoted as it was written: "Sólo los cinco datos fiscales en línea". No customer search and no `customerId` picker on the public page: an anonymous holder of a token must not be able to enumerate a company's customers.
- **S7** — the delivery, the option the requester selected in this session, quoted as it was written: "3 PRs encadenados (~400 líneas cada uno)".

## Tasks

| ID | Spec | What it is | Commit |
| --- | --- | --- | --- |
| `T1` | `S4`, `S5` | **The public read.** A `claimToken` finder on `SalesOrderRepository`; a public controller under `/api/public/companies/{companyId}/tickets/{token}` answering the sale's minimal summary (order number, date, status, currency, subtotal, discount, tax, rounding, total — no items, no payments) plus whether the sale already declares a receiver, never who; the whole use case inside `TenantScope.with(pathCompanyId)`; `/api/public/**` added to the single security chain's public list; `RateLimitFilter` admitting the public path with a bucket keyed by client IP; and the gateway's own half — `api-gateway/.../routes/Routes.java:49-76` lists every proxied prefix and has no `/api/public/**`, while `api-gateway/.../config/SecurityConfig.java:70` ends in `.anyRequest().authenticated()`, so the path is unreachable from a browser until both change. Unknown token, sale of another company, sale of another status → the answers the record states. | PR #1079 |
| `T2` | `S4`, `S6` | **The claim-scoped stamping entry.** A named entry in the fiscal service that stamps on behalf of a ticket: no store gate, `issued_by` written from a stated claim actor rather than from a claim that does not exist, the receiver accepted only inline (a `customerId` in a public body is a 400), and the `claim_token` as the idempotency key so a second `POST` answers the document instead of stamping a second one. The authenticated endpoint keeps its store gate and its `issued_by` byte for byte. | PR #1080 |
| `T3` | `S6`, `S7` | **The page.** `/factura/:companyId/:claimToken` declared before `**` and outside the auth guard, rendering the summary with `MoneyPipe` and the sale's currency, the five fiscal fields, the issue action and the stamped result; a refused or expired ticket states why instead of rendering an empty form. | this pull request |
| `V` | all | **Verification.** An independent verifier over the three slices (risk items 1 and 2), plus `./gradlew test` in `life-control-api` and `npm run test:coverage:check` in `life-control-app-angular`. Verdict per `S#`. | — |

## Log

**L1 (2026-12-03) — the requester's own words that opened this unit, verbatim.** "lo de crear la pagina publica para la facturacion en linea si quedo?" — asked after this session had established, from the tree, that `T4b` was the only remaining half of `S5`. Then, choosing what to continue with: "ok con que continuamos?" and, in the enclosed answers, "T4b — página pública de facturación", "Sólo los cinco datos fiscales en línea", "3 PRs encadenados (~400 líneas cada uno)", "Sí, y marcalo status:approved". `S6` and `S7` are those last three, kept as they were written rather than paraphrased into a decision nobody stated.

**L2 (2026-12-03) — three things the tree says that `T4b`'s row does not, found before the first line was written.** (a) The issue path is **not** reusable as the row implies: the store gate (`FiscalDocumentStamper.java:243` → `FiscalDocumentStoreScope.java:110-125` → `CurrentUserContext.java:388-391`) refuses an anonymous caller with 403, and the snapshot writer (`FiscalDocumentSnapshotWriter.java:901-909`) refuses it with `IllegalStateException` — a 500 — because `issued_by` is `NOT NULL` (`V108:74`). Both are refusals before the first write, so the honest design is a deliberate, named entry that states its actor, not an exemption slipped through two guards. (b) `L8` says "the rate limiter over the path", and the filter admits **only** `/api/users-admin/**` (`RateLimitFilter.java:83-91`): today the public path gets no bucket, no headers and no 429, so the change is one filter and not one property. (c) There is no lookup by token (`SalesOrderRepository`), so the read cannot reuse `claimTicketOf(UUID)`, which is also store-gated.

**L3 (2026-12-03) — the three decisions this record makes, and why each is the smaller surface.** (a) **The receiver is inline only** (`S6`): a `customerId` on the public path is refused, because a search that filters by RFC or name would let any holder of any ticket enumerate a company's customers, and the ticket is a bearer secret with no second factor. A sale that already declares a customer is invoiced to that customer, and the summary states only *that* a receiver is declared — never the name, which would leak one customer's identity to whoever holds another sale's ticket. (b) **`issued_by` is written from a stated claim actor.** It is `NOT NULL` and the column is the audit trail of who issued; a public claim has no subject, so the value names the ticket (`ticket:<salesOrderId>`) instead of inventing a username, and no column is added: a second "claimed_by" column would be a second place where one fact lives. (c) **The `claim_token` is the attempt key.** The authenticated flow takes an operator-chosen `attemptKey`; an anonymous customer has no such thing, and reusing the token means a double click, a retried request or a refreshed page answers the same document instead of stamping a second one — which matters more here than anywhere, because a stamped document cannot be recomputed.

**L4 (2026-12-03) — the delivery, and what the split is for (`S7`).** Three chained pull requests, each a slice a reviewer can read alone: the public read, the claim-scoped stamping entry, the page. The chain is a dependency statement — `T2` needs the finder `T1` writes, `T3` needs both endpoints — not a size budget applied after the fact. The cost this accepts, stated rather than discovered: the unit is not usable end to end until the third pull request lands, so a merge of the first two alone leaves an endpoint nobody calls. That is the price of not paying for a ~1200-line security review in one diff, and it was chosen by the person who pays it.

**L5 (2026-12-03) — the gateway was missing from `T1`, and a subagent cannot read a worktree nobody trusted.** Two facts found while mapping the first slice, both before its first test. (a) **The path is not reachable as scoped.** `api-gateway/src/main/java/…/routes/Routes.java:49-76` lists every proxied prefix explicitly and has no `/api/public/**`, and the gateway's own `config/SecurityConfig.java:70` ends in `.anyRequest().authenticated()`. A public endpoint the browser cannot reach is not a public endpoint, so the gateway's route and its permit entry move into `T1`: the slice is "the ticket is readable without a session", and it ends at the edge, not at the API. (b) **The harness refused the worktree to every subagent.** `/home/leo3nava/workspace/LifeControl-worktrees/feat-public-invoicing-page` answered *"Gentle AI safety policy blocked the path access because it was not confirmed"*, because a worktree is not a descendant of the trusted anchor and the parent directory `~/workspace/LifeControl-worktrees` has no trust entry. The parent session keeps read and write access, so the work is not blocked — but `V` is, because an independent verifier is a subagent: until that directory is trusted, "verified" cannot be claimed for this unit, and the record says so here rather than discovering it at the end. That concern was resolved without a global setting: `T1` ran as a worker launched with the worktree named as its `workspace_root`, which authorizes that path for that child and nothing else.

**L6 (2026-12-03) — `T1` is written and green, and the six things the slice decided that its brief did not state.** (a) **The fixture, and why it had to grow.** A sale created through the API with no lines is `DRAFT` and cannot be charged as it stands, so the two token cases create a sale with one real line of a stocked variant and drive it through the suite's own `chargeFromItsCurrentState`; no charge path was invented for the test. (b) **`enabled` is not filtered by the finder**, so a soft-deleted `COMPLETED` sale still answers 200 — and that mirrors `claimTicketOf`, whose QR endpoint answers a deleted sale's ticket too. Refusing it publicly would make the page say "not invoiceable" about a ticket the operator has just handed over, which is worse than a summary of a sale the counter no longer lists. One predicate, if that changes. (c) **`status` is the enum's code as a `String`**, matching `SalesOrderResponse.status`, so the page never needs a catalog read. (d) **An unreadable currency is an `IllegalStateException`**, not a null amount, mirroring `SalesOrderService.currencyOf` and `FiscalDocumentSnapshotWriter.currencyOf`: a summary that omits the currency is the defect those two exist to refuse. (e) **A blank token or a null company id short-circuits to empty**, so a malformed path never becomes a query. (f) **The gateway is in this slice**, both the route and the permit entry, because the acceptance criterion is that a browser reaches the surface, not that a controller exists.

**Measured, and by whom.** The parent's own run: `--tests '*SalesOrderIntegrationTest*ClaimTokenTests*' --tests '*SecurityConfigAccessTest*'` → **21 tests, 0 failures, 0 errors, 0 skipped** (13 in the ticket class, 8 in the chain class). The slice's worker ran the whole module — **5345 tests, 0 failures, 0 errors, 0 skipped** across 1203 classes — and the gateway — **33 tests, 0 failures**, with `GatewayRouteCoverageTests` exercising the new route and failing without it — plus `spotlessApply spotlessCheck` clean on both. The RED the slice answered was observed before any of it: three cases at **401**.

**L8 (2026-12-03) — `T1` is pull request #1079, slice 1 of 3.** Pushed as `feat/public-invoicing-page` with `Refs #1078` and the chain declaration, not `Closes`: the issue stays open until the third slice lands, which is the template's rule for a slice that is not the last. The `T1` row is filled with the pull request number and not with a commit hash, for the reason `L7` records.

**One pin added after the fact, stated as such.** The rate limiter's admission of `/api/public/companies/` was implemented before it had a case, so `shouldNotFilter_PublicTicketPath_WhenEnabled` in `RateLimitFilterTest` **pins** the rule instead of driving it. Its RED was never observed, and no evidence is claimed for one: what was observed is the 401 that opened the slice, which is the refusal the missing admission produced.

**L7 (2026-12-03) — `T1` closes as one commit on `feat/public-invoicing-page`, and the slice states its own size instead of being measured after the fact.** 13 files, **529 authored changed lines**: 468 of code and tests plus 61 of this record, which travels in the pull request that carries the work. Over the ~400-line budget by 129, and the number has a reason rather than a defence: 87 of those lines are the completed-sale fixture the slice could not avoid — a lineless created sale is `DRAFT` and unchargeable, so the token cases need a sale with a real line driven to `COMPLETED` through the suite's own charge helper. The rest is one controller, one DTO, one service, one finder, two security chains, one filter, two properties and three tests. **Delivery**: this is pull request **1 of 3** (`S7`); the unit is not usable end to end until `T3` lands, which `L4` already states as the accepted cost. **The commit is cited as the pull request it becomes, never as a hash**: the first draft of this entry named one, and a `--amend` immediately rewrote it — a SHA that still resolves as an object while no longer naming the branch's commit is exactly the citation this repository refuses, so the `T1` row below is filled from the pull request, not from the log.

**L9 (2026-12-04) — `T2` is written, and the five decisions its row does not state.** (a) **The write is a `POST` on
the read's own path** (`/api/public/companies/{companyId}/tickets/{token}`) and not a deeper `/invoice` segment. Both
security chains admit that path as a single-segment pattern without narrowing the method, so the write travels the
door the read already opened and **no permit was widened**; a deeper path would have needed a second entry in two
chains, and a segment spent on a verb is a segment the next verb can reuse. (b) **The store gate is skipped, and what
replaces it is the credential.** The gate answers "may this caller act on this store" and there is no caller: the
token names exactly one sale inside one stated company, the service resolves the sale **by that token under that
company**, and the sale id the stamper receives comes from the row and never from the request. (c) **`issued_by`
names the ticket** (`ticket:<salesOrderId>`) because a claim has neither a `sub` nor a `preferred_username`, and a
column nobody can stand behind is worse than one that answers "which ticket asked". The seam is a parameter on the
snapshot writer, checked before the claims and never merged with them, so the authenticated path still writes the
operator byte for byte. (d) **The already-invoiced `409` is restated for this path.** The guard is the counter's — one
`requireNoOtherStamp`, before the authority is called — but its sentence names the existing document and its fiscal
UUID, which an operator may read and an anonymous ticket holder may not; the public entry catches that refusal and
answers `409` about the **sale** and stops there. (e) **The test class commits on purpose.** The public entry opens
its own transaction (the scope must exist when the boundary begins), so a test transaction would make the seeded sale
invisible to it: the fixture seeds inside a `TransactionTemplate` that commits, every armed-table read goes through
`TenantFixtures.inTenant`, and the class deletes its own document tree on the way out. What that costs is stated
rather than discovered: a committed document is permanent and pins the sale lines it names, so the teardown deletes
by `company_id` through the container superuser with `session_replication_role = replica` — the mechanism
`TenantFixtures.deleteBook` and `deleteStockLedger` already use — and a wider `WHERE` would be visible in review.

**L10 (2026-12-04) — what was measured for `T2`, and by whom.** The RED came first and it was the right red: the five
new cases answered **5/5 at 405** before the handler existed. After it: the new class is **5 tests, 0 failures**, the
focused fiscal set is **254 tests, 0 failures, 0 errors, 0 skipped** across 43 classes — including the pins that the
authenticated path and the store gate did not move (`Fiscal document issue (#927)` 15/15, `Cross-store authorization
of the fiscal surface` 11/11, `Fiscal document snapshot writer` 31/31, `Fiscal stamp attempt` 8/8, the two
cancellation and reprint suites, `FiscalProviderFailure*`, `RateLimitFilterTest` 16/16 and `SecurityConfigAccessTest`
8/8) — and the whole module is **5351 tests, 0 failures, 0 errors, 0 skipped** in 1204 classes, with
`spotlessCheck spotbugsMain` clean. The worker that ran the gate found the one defect the parent's own run had not:
because the class commits, two cases collided on `uq_fiscal_document_uuid_fiscal` (the double's fixed UUID is
unique table-wide) and 102 sibling cases failed deleting `sales_order_items` against
`fiscal_document_line_sales_order_item_id_fkey`. The fix is in the fixture (a teardown that removes this class's own
tree), not in a weakened assertion, and the pair `PublicTicketInvoicingHttpIntegrationTest` +
`SalesOrderIntegrationTest` was run together to prove the order-independence — 107 tests, 0 failures.

**The slice states its own size.** 881 authored changed lines, cut into three commits so each one is a unit a
reviewer can read alone: the production code (417), the test class (413) and this record (43). The production half is
over the ~400-line budget by 17, and the reason is the seam rather than padding: the stated actor crosses two classes
(the snapshot writer and the stamper), the two refusals are two files because one is the entry's shape rule and the
other restates a counter refusal for an anonymous caller, and the controller's own javadoc carries the three
decisions a reader would otherwise have to infer from the diff.

**One build break, stated as such.** The first version of the controller's javadoc wrote the wildcard path literally
(`/api/public/companies/*/tickets/*`), and the `*/` inside it closed the block comment: 17 compile errors, none of
which pointed at the comment. The path is now described in prose. It is recorded because a reviewer diffing this
slice would not see the cause and would see only the fix.

**L11 (2026-12-04) — the independent verdict on `T2`, and the four findings it produced.** The verifier read this
record and judged `S4` **pass** (the tenant comes from the path and the sale id from the row the token resolved — no
request field names a sale, a store or a company) and `S6` **pass**, with no blockers on any of its nine checks and
`spotlessCheck` clean. It then measured four holes, all of them in the slice's evidence rather than in its behaviour,
and the first one was a hole in the code's only guard:

- **`F1`, and it is the one that mattered.** Deleting `requireInlineReceiver` left the suite at **5/5 green**, and a
  body stating **only** `customerId` answered **201** — an anonymous ticket holder invoicing to any customer id they
  cared to guess, which is exactly what `S6` exists to prevent. The case that existed sent `customerId` beside the
  five facts, and the snapshot writer's own `ofBothShapes` refusal answered an equivalent `400`, so the status the
  test asserted could not tell the two rules apart. The case now sends only `customerId`, expects the entry's own
  sentence (`inline only`) and asserts zero documents; with the guard removed it is **400 expected, 201 observed**.
  That is the lesson worth keeping: a `400` is not a proof when two different rules produce one, and the message — not
  the status — is what pins which rule ran.
- **`F2`/`F3` — the missing claims.** The replay and the `409` asserted row counts but never that the authority was
  not called; the provider and sealer counters are now asserted. And two `404` causes were unproven: a ticket of
  another company (nothing written in either company) and a sale that is not `COMPLETED` (calls nothing), the latter
  downgraded through the container superuser with `replication_role = replica` because `V68`'s transition trigger
  refuses an ordinary `UPDATE`.
- **`F4` — the credential was being written down.** Using the token as the attempt key put the bearer secret in
  `fiscal_document.attempt_key` and in the INFO lines both fiscal classes print. The entry now derives the key as the
  base64url-unpadded **SHA-256 of the token** (43 characters, the shape `V116` already uses), so the fiscal layer
  never receives the credential and the idempotency is unchanged — the same ticket still derives the same key, which
  is what makes a replay a replay. The cost is stated rather than hidden: an operator reading `attempt_key` can no
  longer tell which printed ticket produced a document, because that is the property being bought.
- **`F5`/`F6`, reported and not acted on.** A whitespace ticket segment answers `400` with an empty body instead of
  `404`, and it reproduces on the read path too, so it predates this slice (`T1`). And `stampOnBehalfOfTicket` has no
  store assertion of its own: an authenticated operator who holds a token can stamp a sale of a store they are not
  authorized for, with the row attributing it to `ticket:<salesOrderId>` and not to them. That is the design `L9(b)`
  and `L9(c)` state — attribution by entry, not by person — so it is a property a reader should see and not a defect;
  `T3` and any later slice that widens who may hold a token should revisit it.

**The numbers after `L11`.** The class is **8 cases** (5 kept, 3 added, 2 renamed to state the rule), the focused
fiscal set is **257 tests, 0 failures, 0 errors, 0 skipped**, and the whole module is **5354 tests, 0 failures, 0
errors, 0 skipped** in 1204 classes, with `spotlessCheck spotbugsMain` clean. Those supersede the counts in `L10`,
which measured the slice before the verification. The slice now spans **888 authored lines** across its first three
commits plus the correction commit for these four findings, and the last of them — the digest — is the only one that
changed behaviour rather than evidence.

**L12 (2026-12-04) — `T3` is written: the page, and the six things its row leaves open.** (a) **The shell is skipped
by the route's own `data`, not by a layout parent route.** `app.html` mounts `app-header` for every route, and that
header's `ngOnInit` issues an authenticated `GET /api/companies` on mount and paints a Login button — so a public page
inside the shell fetches with no session and shows chrome that is not the visitor's. A layout route is the tidier
model and would move every existing path into a children array: the whole routing table, shared by twenty screens
this slice does not touch, for one page. The gate is `showShell = <the first navigation has settled> && <the matched
route does not declare publicPage>`, and the outlet stays outside the conditionals so a navigation across the
boundary never rebuilds it. **The first version of this was wrong, and this record said so before the code did**: it
seeded the flag from `router.routerState.snapshot.root` at construction and its own comment claimed that prevented
the flash. It did not — `ApplicationRef` runs its first `tick()` before the bootstrap listener starts the initial
navigation, so that snapshot holds no matched chain and a direct load of a ticket URL painted header, footer and a
`GET /api/companies` with no session for as long as the lazy chunk took to arrive. The independent verifier measured
it (`F1` of `L13`), which is the only reason it is not shipping. This is
**risk item 3** and is stated as such: the shell is shared code that behaviour nobody asked about also uses, which is
why it went in its own commit and through an independent verifier. (b) **The five facts are the page's own rule**, not
`fiscal-profile-complete.ts`: that one treats "nothing stated" as a cash customer — right for an operator, false for a
claim — and omits the RFC. (c) **`receiverDeclared: true` hides the form and posts no body**, and the action stays
visible: the API's writer invoices the sale's own customer, and hiding the action too would leave the visitor with
nothing to issue. The sentence says the invoice goes to the already-declared receiver and never names who, because
the summary sends *that* one exists and not who. (d) **The CFDI is a download, never rendered**, and a replay is a
success with its own sentence — `stampedByThisAttempt: false` is not a failure. (e) **The read's `404` is a state**, so
both calls carry `SKIP_ERROR_NOTIFICATION`: the global interceptor toasts every `HttpErrorResponse` and a toast for the
ticket's own state is wrong. Nothing is suppressed app-wide. (f) **`"expired"` in the row has no counterpart in the
API.** No contract expires a token — `T5`, the cut-off window, is a different unit — so an expired or refused ticket
is the same single `404` state and the page renders that one sentence. That is a narrowing of the row's wording, not
of its intent, and it is written here instead of being discovered later.

**Measured for `T3`, and by whom.** The output of the slice's worker: the RED was the feature not existing plus three
real assertion failures in the routes spec (`expected -1 to be greater than or equal to 0`, `expected undefined to be
deeply equal { publicPage: true }`), then green after implementation with four cases fixed on their own causes — the
shell spec was matching the page's own `<header>`, the spec's `DatePipe` had no locale data, the replay copy disagreed
with the assertion, and an empty-bodied `400` fell through the shared fallback. After `L13`'s fix, the final numbers:
`npm run lint` passes; `npm test` is **221 files / 4470 tests, 0 failed**; `npm run test:coverage:check` passes with
statements **87.61%**, branches **86.69%**, functions **81.68%** and lines **90.38%**. Per file: `public-invoice.service`
and `receiver-facts` 100% on all four; `app.ts` 14/14 lines and 14/14 branches, `app.html` 9/9 and 4/4; the page
component **90/94 lines (95.74%)** with branches 53/60, its template 110/112 (98.21%). `npm run build` completes with
the pre-existing `bundle initial exceeded maximum budget` warning: the base commit `56c80c63` was measured in a scratch
copy at **900.25 kB**, already over by 245 bytes, the page took it to 900.98 kB and `L13` to **901.17 kB** — the
warning predates the slice, `angular.json` is not in the diff, and no budget was widened. The uncovered lines are
named rather than rounded off: `ticket-invoice.ts` 182 (`submit`'s second-call guard), 229 (`downloadXml`'s early
return), 247 (the download `catch`) and 304 (the shared fallback for a status that is not 400/404/409/429); its
template 3 and 118 (the loading paragraph and the download-failure paragraph); and seven zero-count branches, the
`?? ''` path-param fallbacks among them. The earlier figures this entry carried were taken from the tree before
`L13` and were wrong in two directions: they counted 12 page cases where there are 19, and named `reload()` as
uncovered when it is covered and missed four lines that are not.

**The slice states its own size.** 1981 authored lines in seven commits, and the shape is the cut: the shell change with
its spec (risk item 3, alone), the wire model with the calls and the five-fact rule (417), the page with its template
and styles (658), the page's cases, the shell's cases, this record, and then `L13`'s fix (198) as its own commit for
the same reason the shell went alone. One commit is over the ~400-line budget and the reason is not padding: a screen's
component, template and styles are one artifact a reviewer reads together, and cutting the styles out of it would be
a smaller diff and a worse read.

**L13 (2026-12-04) — the verifier found that the shell painted first, and the fix is two facts instead of one.** `F1`
was not a nit. The first version seeded the public flag from `router.routerState.snapshot.root` at construction and
asserted, in a comment and in `L12(a)`, that this kept the operator's chrome off a ticket page. It did not:
`ApplicationRef._loadComponent` runs its first `tick()` **before** the `APP_BOOTSTRAP_LISTENER` where the router
starts its initial navigation (`INITIAL_NAVIGATION` default 1 is non-blocking), so at that tick the snapshot has no
matched chain, `declaresPublicPage` answered false for every URL, and a direct load of `/factura/...` rendered
`header[app-header]`, `footer[app-footer]` and `app-notification-toast` — and fired the header's authenticated
`GET /api/companies` with no token — for as long as the lazy chunk took. The chrome went away on `NavigationEnd`. The
verifier measured it with a probe that found the header present and the request issued; the record is corrected where
it claimed otherwise, which is the part worth keeping: a comment that states a property nobody measured is a claim,
not a fact.

**The fix, and why there is no smaller one.** `showShell` is now `<the first navigation has settled> && <the matched
route does not declare publicPage>`. Both halves are necessary: the route flag cannot answer before the router has
matched anything, and "settled" alone cannot tell a public page from an operator's screen. The alternatives were
examined and rejected on measurement, not taste: at that tick `router.routerState.snapshot.root` has no chain,
`router.url` is `/`, `getCurrentNavigation()` is null and no event has fired, so the only route-derived answer is "not
matched yet"; a browser-URL check is the path literal the route flag exists to avoid, and matching the URL against the
config is something the router does not expose before it navigates. **The cost, stated:** a normal screen's chrome now
appears with the first `NavigationEnd` instead of one frame earlier. That is not a visible regression — before that
navigation the outlet renders nothing, so the chrome used to appear alone on an empty screen and now appears with it.

**What the verifier also found, and what each answer was.** `F3`: the read's `429` fell into the shared "unexpected
error" copy while the stamp's had its own sentence, so the claim "each refusal has the page's own copy" was one state
too broad — the read now answers with the same constant the stamp uses. `F5`: the object URL was revoked in the same
task as the click, which WebKit has historically treated as an aborted download — it is revoked one task later.
`F2`: the crossing and the bootstrap tick had no case; there are three now, and the bootstrap one is the RED the fix
was written against. `F4`: the counts in `L12` were wrong and are corrected above. `F6`: the page reads its parameters
from `route.snapshot` once, so a same-config navigation to another ticket would keep the old token — no in-app link
does that, and it is recorded rather than fixed, because the fix would be a subscription this page does not need.
Two things the verifier asked for and could not delete are gone: its scratch copy under `/tmp`, and the symlink inside
it that a `rm -rf` must not follow.

**What the verifier confirmed, so it is not re-litigated.** The POST body is exactly the five facts (`ticket-invoice.ts`)
and no `customerId`; the wire model has no `customerId` member at all; `receiverDeclared` renders one sentence and no
identity; no amount is summed in the browser; `SKIP_ERROR_NOTIFICATION` sits on the two calls only and
`error-interceptor.ts` is untouched; both components are standalone and `OnPush` with `toSignal`/`takeUntilDestroyed`
and no `any`; and four mutation probes each failed exactly one case — removing the five-fact guard, the
`receiverDeclared` branch, the `404` branch, and the route flag each broke its own assertion and nothing else. That
last part is the real answer to "would the tests notice", and it is the reason this slice is not merely covered but
held.

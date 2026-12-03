# ODD feature: sale-receiver-at-issue

**Repository**: LifeControl — `life-control-app-angular` (the sale screen's header write and the fiscal panel's receiver read); `T3`–`T6` also touch `life-control-api` · `odd/tasks/`
**Worktree**: `~/workspace/LifeControl-worktrees/feat-receiver-at-issue` (`T3`); the first two tasks landed from `~/workspace/LifeControl-worktrees/fix-sales-receiver-persistence`
**Status**: implemented — `T1`, `T2` and `T3` are this record's content, delivered in two pull requests because the screen fix and the API decoupling are separate review slices: the receiver an operator picks on an existing sale is written to that sale and the fiscal panel re-reads it; and the receiver now also enters at **issue**, so a counter sale is invoiceable — as an existing customer or as the five inline fiscal facts, which leave behind the `customers` row the next sale reuses, while a sale that names a customer keeps it and a stated receiver that contradicts it is refused instead of ignored. `T4`–`T6` are **deferred**: the ticket token, the cut-off window and the monthly global invoice depend on `T3`, which is now delivered, and `T6` additionally on a measurement — how many tickets are actually claimed — that no run has produced. `T7` is deferred because deleting a path 14 spec call sites exercise is its own review slice.
**Created**: 2026-12-01 · **Risk**: item 1 — the receiver this record can now supply is written into a document `V108` makes append-only, so a wrong receiver is a permanent record with the authority. The guard is a refusal before the first write, not a cleanup afterwards: the shape rule, the divergence rule and the contradiction rule all answer 400 with no row created. No migration, no endpoint and no credential is added, and the request's new field is optional, so a caller that omits it keeps the previous behavior byte for byte.

## Objective

Answer the operator's question *why can this sale not be invoiced*, and make the answer something the screen can fix. Two facts decide it, and today they cannot meet: a sale's receiver is written only by a save the template never offers, and the panel that reports the missing receiver reads the sale **once**, at mount.

## Problem — measured in the tree, not inferred

| Fact | Evidence |
| --- | --- |
| The reported sentence is the panel's own, emitted when the sale names no customer | `fiscal-document-panel.ts:620-623`, headline `GAP_HEADLINES.receiver.incomplete` at `:70-78` |
| The API enforces the same rule and refuses the stamp | `FiscalDocumentSnapshotWriter.java:312-320` (`requireReceiver`), `:326` (profile complete), `:332` (RFC), refusing with `FiscalReceiverProfileIncompleteException` → `409` |
| The receiver could only be written by `onSave`, and the template carries no submit control | `sales-order-edit.html` has two `<button>`s (`:18` scan toggle, `:28` back); the `<form (ngSubmit)="onSave()">` at `:76` has none, so `onSave()` (`sales-order-edit.ts:780`) is called from the specs only |
| A charged sale is terminal: the header can never gain a receiver afterwards | `SalesOrderService.java:343` `requireOrderNotTerminal(so)` before `so.setCustomerId(...)` at `:344`; `:968-975` throws `SalesOrderAlreadyFinalizedException` |
| The panel read the receiver once, in `ngOnInit`, so a value that changed later was never re-read | `fiscal-document-panel.ts:391` `loadReceiver()`; no `effect`/`ngOnChanges` anywhere in the file; the spec set every input before the first `detectChanges` (`fiscal-document-panel.spec.ts:249-254`) |
| A counter sale states no receiver **by design**, and the placeholder was deleted on purpose | `V105__customer_tenant_isolation.sql:104` (`DROP NOT NULL`), `:135` (`DELETE` of the seeded row); rationale verbatim in `customer-tenant-isolation.md:48`: *"the fictitious customer existed to satisfy a `NOT NULL`, not a fact of the business"* |
| Issuing carries only the sale: there is no field through which a receiver could arrive | `FiscalDocumentIssueRequest.java:26` — `record FiscalDocumentIssueRequest(@NotNull UUID salesOrderId, String attemptKey)` |
| The document already stores the receiver independently of `customers` | `V109__fiscal_document_snapshot.sql:69-73` — five `NOT NULL` text columns (`receptor_rfc`, `receptor_name`, `receptor_regimen`, `receptor_zip_code`, `receptor_uso_cfdi`); `V109:169` adds no FK to `customers` |
| One live stamped document per sale, so a wrong receiver is corrected by cancelling | `V108__fiscal_document.sql:144-145` (partial unique index on `status = 'STAMPED'`) |
| Invoicing is one document per sale: no aggregate path exists | `V108__fiscal_document.sql:84` — `CHECK (source_type IN ('SALES_ORDER'))` |
| A ticket's number does not resolve a sale to anything: the repository method has no caller | `SalesOrderRepository.java:40` `findByOrderNumber`; `SalesOrderController.java:61-68` takes a `UUID`, and the list's `search` is a `LIKE` filter (`SalesOrderRepository.java:51`) |
| The app has no print surface at all, so the ticket the record speaks of is not an artifact yet | zero matches for `window.print`, `@media print` or a receipt component under `life-control-app-angular/src` |
| No generic/consumer customer survives anywhere | `is_generic` / `XAXX010101000` / `mostrador` as data: zero matches in `src/main/java`; `customers.rfc` is nullable with **no** unique index (`V1__baseline_schema.sql:381-395`) |

## Specs

Quoted verbatim from the operator's request in the session that opened this record. The Spanish is the
requester's own, typos included, and is not rewritten.

- **S1** — "puedes revisar en el modulo de ventas el erro El receptor no puede recibir el documento:

La venta no declara cliente, y un documento fiscal necesita un receptor."

- **S2** — "no veo ningun boton de guardar"
- **S3** — "se debe de poder hacer la venta sin guardar"
- **S4** — "que se tuviera que hacer para poder separa las ventas de cliente general con la facturación"
- **S5** — "para que los clientes puedan facturar en linea con su ticket antes del corte del mes"
- **S6** — "por default deberia estar preseleccionado el cliente general"

## The requester's three decisions

Taken in the same session, quoted verbatim, and they are what `T3`–`T6` are written against:

| Question | Answer |
| --- | --- |
| Who stamps a counter sale? | "Las dos cosas" — the operator at the counter **and** the customer online |
| What happens to a ticket nobody claimed before the cut-off? | "Factura global al cerrar el mes" |
| Does the general customer have to be a real `customers` row? | Asked back as "que es lo mejor y mas mantenible?"; recommended **no row**, and the requester answered "esta bien sin la fila". `S6` is answered by not adding one, and the reasoning is recorded below because a future session will ask again |

## Why not a generic row (`S6`) — decided, not merely argued

`S6` asks for the general customer to be preselected, and the decision is that no row is added: a counter
sale states no receiver, which is what it is. Recorded because the next session will read `S6` and reach for a
seed. Three costs, all visible in the tree:

1. It would pass the profile check and stamp against `XAXX` semantics — `fiscalProfileComplete()` at
   `FiscalDocumentSnapshotWriter.java:326` cannot tell a real receiver from a placeholder, so every counter
   sale would acquire a receiver the business does not have.
2. An incomplete row moves the message from *"la venta no declara cliente"* to *"El cliente no declara ningún
   dato fiscal"* (`fiscal-document-panel.ts:157-163`), losing the distinction `V105` was written to restore.
3. It needs an owner of its own: a row per company, seeded on creation and backfilled, plus a flag that
   separates "generic" from "a real customer whose name resembles it". `V3` seeded one with a fixed UUID and
   `V105` had to delete it; repeating that per tenant is the same defect with more rows.

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S2, S3 | The receiver picked on an existing sale is written when it is picked: `onCustomerSelected` issues `PUT /api/sales-orders/{id}` and holds the server's answer in `loadedOrder`. A refused write restores the selector and reports the API's own sentence. The latest pick wins, so a slow answer cannot overwrite a newer one | `sales-order-edit.spec.ts` — "receiver persistence", 3 cases |
| T2 | S1, S2 | The fiscal panel re-reads the receiver the sale states, in an `effect` on `customerId()`, instead of once in `ngOnInit`. The gap it reports follows the sale | `fiscal-document-panel.spec.ts` — "re-reads the receiver when the sale states one after the panel mounted" |
| T3 | S1, S4 | The receiver enters at issue. `FiscalDocumentIssueRequest` gains an optional receiver — an existing `customerId` **or** the five inline fiscal facts — and `FiscalDocumentSnapshotWriter` uses it **only when the sale declares no customer**: when the sale names one, that one is used and the request cannot change it. A stated receiver is validated whatever the sale says, and one that contradicts the receiver the sale names is a `400` naming both. Inline facts also create the `customers` row, reused by RFC when the company already has one (the RFC is compared case-insensitively and stored upper-case, so one taxpayer is one row); the sale keeps `customer_id = NULL` because a `Completed` sale is terminal | `FiscalDocumentSnapshotWriterIntegrationTest` — 15 cases: the inline receiver is snapshotted and its row created, a `customerId` on a counter sale is snapshotted, a sale that names a customer accepts the same receiver it states (both shapes) and refuses one that contradicts it (another `customerId`, another taxpayer's RFC, its own RFC with other facts) naming both identities, the same taxpayer stated in another case reuses its row, an identical stored customer is reused, a divergent one is refused naming the fact, an incomplete one gets the profile refusal, a foreign company's customer is refused, and both/neither/partial shapes are refused with nothing written — on a sale that names a customer as well as on a counter sale; `FiscalDocumentIssueHttpIntegrationTest` — 8 cases: a counter sale with no receiver is still the `409` that names it, the counter sale is stamped `201` with the inline receiver and its customer row, a sale stating its own customer is stamped `201` with it, a sale stating another is a `400` naming both, an inline receiver that disagrees with the stored row is a `400` naming the fact, and both/neither/partial shapes are `400` that write nothing |
| T4a | S5 | The ticket's claim token: `sales_orders.claim_token` (32 random bytes, base64url), generated when the sale is created, unique per company by a partial index, and returned in the sale's response so the ticket can print it. Nullable, because the sales that exist before this unit are not claimable online — the requester said «todavia no existen ventas», so no backfill is written | `V116__sales_order_claim_token.sql` and `SalesOrderIntegrationTest` — "5.x The ticket's claim token", 9 cases: a created sale answers 43 base64url characters, two sales of one company answer different tokens, the partial index `uq_sales_orders_company_claim_token` refuses the duplicate by its own name and leaves the row as it was, two sales of one company may both hold no token and both stay readable, the same token in two companies is stored by both because the key is scoped while this company's principal still cannot read that sale, a row whose token is `NULL` is still readable, the token is not derived from the printed number, a body carrying `claimToken` is a `400` that writes nothing next to an accepted create answering a token of its own, and the token survives a header rewrite and a charge |
| T4b | S5 | **Deferred.** The unauthenticated surface a customer reaches with that token: read the minimal summary and issue the document. The tenant comes from the **path** (`/api/public/companies/{companyId}/tickets/{token}`), so the service opens its own scope and the armed tables stay armed — no `SECURITY DEFINER` (which `V61:951` and `V100:538` make a migration failure) and no table exempted from the RLS inventory | not written: the first unauthenticated business surface in this tree, so it gets its own review |
| T5 | S5 | **Deferred.** The cut-off window: a per-company period and cut-off date the refusal can name, deterministic and auditable, never `now()` | not written: depends on T3 |
| T6 | S5 | **Deferred.** The monthly global invoice: a new `source_type` (today `V108:84` admits `SALES_ORDER` only) and an aggregate document per period | not written: depends on T5 and on how many tickets go unclaimed |
| T8 | S5 | The printed ticket the operator hands over. The API renders the QR — a new `GET /api/sales-orders/{id}/claim-qr` answering `image/svg+xml`, generated server-side from `app.ticket.public-base-url` + `/factura/{companyId}/{claimToken}`, `404` when the base URL is blank, when the sale carries no token **or when the sale is not `Completed`**, and `403` when the sale is another store's, like every other id-addressed path of that controller — and the sale screen prints the ticket **automatically once the charge succeeds**, fetching the image as a blob because an `<img src>` carries no bearer token. A `404` omits the claim block instead of printing a link that opens nothing | `SalesOrderIntegrationTest` — "5.y The ticket's QR", 6 cases: the answered body is a QR module grid (four modules of quiet zone and three finder patterns, read from the SVG, so not a golden image), one sale renders the same bytes twice while another renders different ones, a sale with no token is `404` beside a control sale that answers `200`, a sale of another store is `403` — the same answer every other id-addressed path of this controller gives — while its own store still gets the image, a caller holding neither `lc-admin` nor `lc-sales` is `403`, and a blank `app.ticket.public-base-url` is `404` for a sale that has a token; `TicketPropertiesTest` — 4 cases pin the exact URL (`base URL + /factura/{companyId}/{claimToken}`), that a trailing slash is not doubled, and that absent, empty and blank all read as "no public page". An uncharged sale is `404` too. The served SVG is also **decoded back to the URL the contract names** by `ClaimQrSvgTest` + `ClaimQrProbe`, the assertion that catches the endpoint wiring the sale's id where the company's belongs. The screen is the same unit: `sales-order-ticket.spec.ts` — 9 cases for the server's values against a local sum, the blob hand-off with its `revokeObjectURL`, a `404` that leaves the receipt and drops the claim block, the print latch, and the `printing-ticket` body class added and removed on `afterprint`. 289 API and 295 Angular tests |

## The ticket's contract (`T8`)

Written here because two surfaces implement it and they fail if they disagree:

- **The API owns the URL shape.** `app.ticket.public-base-url` (blank by default) is concatenated with `/factura/{companyId}/{claimToken}`. The caller never states the URL, so a QR can never point somewhere the server did not choose.
- **Blank base URL is not an error, it is a deployment that has no public page yet.** The endpoint answers `404` and the screen prints the ticket without the claim block. A QR that opens nothing is worse than no QR, and this is the one state where the honest output is silence.
- **The image travels as a blob.** The app authenticates with a bearer token, which an `<img src>` cannot send, so the screen fetches `responseType: 'blob'`, renders the object URL and revokes it on destroy — the same hand-off the fiscal panel already uses for the XML reprint.
- **The ticket is a receipt.** Store, folio, date, lines, total and the claim block. It prints only for a `Completed` sale, from the same status vocabulary the fiscal panel reads.
- **A `404` from the QR endpoint never blocks printing.** The claim block is the part that goes; the receipt is the part that stays.
- **The endpoint serves a ticket, so it serves only a sale that has one.** A `claim_token` exists from the moment the sale is created, but a `Draft` or `Pending` sale is not a purchase yet: the QR answers the same `404` a token-less sale answers until the sale is `Completed`. Without that, `T4b` would make an uncharged sale claimable the day it lands — the verifier caught this and the endpoint refuses it.
- **A sale of another store answers `403`**, the same answer the read, the edit, the charge and the delete of that controller already give. A `404` was written first and reversed during the parent's review: it would be a second shape for one denial, and it would hide nothing, because the sibling `GET /{id}` names the same sale to the same caller with `403`. The public surface (`T4b`) is the one that must not distinguish, because there the caller has no other door.
- **`window.print()` opens the browser's dialog; a kiosk-mode browser prints without it.** Silently suppressing the dialog needs a browser flag, not code, and this record states it rather than pretending the print is invisible.

**Slice boundaries.** The four commits this record travels in are the contract (`FiscalReceiverRequest`, its three refusals, the scoped RFC lookup and the inline creation), the writer (`FiscalDocumentSnapshotWriter` and its suite), the endpoint (`FiscalDocumentController` and the HTTP suite) and this record. Each one builds alone. Together they are ~1500 authored lines, well past the ~400 the review budget names, and the cuts are commits **inside one pull request** rather than a chain: the four are one behavior, and a chain is for units independent of each other (`CONTRIBUTING.md` §3). The size is stated here so the reviewer meets it as a decision and not as a surprise. **`T4a` is two commits** — `V116` with the generation and the response component, then this record — and 674 lines, of which 410 are the nine cases that pin the partial index, the request-supplied token and the token surviving a rewrite; the tests are the bulk because the credential is worth more evidence than the code that produces it. **`T8` is three commits** — the API half, the Angular half and this record — and 2065 lines, of which the tests are more than half. The two halves are independent files that must agree on one contract, which is exactly why they are two commits inside one PR and not a chain: neither can land without the other, and a chain is for units that can.

## Non-goals

- **N1** — Capturing a fiscal profile from the sale screen. `T2` reports the receiver's state; the capture is
  `T3`'s, at issue.
- **N2** — A generic customer row, argued against above and not implemented.
- **N3** — Any change to the sale's terminal rule. `T3` moves the receiver's origin, not the state machine.

## What decides T6

One number: how many tickets are claimed in a period. If the operator invoices at the counter for almost
every sale, the global document is one nobody reads; if a large share goes unclaimed, it is the only thing
that turns those sales into something the authority accepts. `T4` produces that number, and `T6` should not
be written before it exists.

## Log

- **L1** — "puedes revisar en el modulo de ventas el erro El receptor no puede recibir el documento:

La venta no declara cliente, y un documento fiscal necesita un receptor."
- **L2** — "no entiendo, ahorita si tngo seleccionado un cliente y le doy en charge, tengo que hacer algo angtes"
- **L3** — "no veo ningun boton de guardar" — which turned the review from a question about data into a
  defect: `onSave` was unreachable from the screen, so the receiver could never be persisted on an existing
  sale.
- **L4** — "no, no me parese bien el flujo, por default deberia estar preseleccionado el cliente general y se
  debe de poder hacer la venta sin guardar, que se tuviera que hacer para poder separa las ventas de cliente
  general con la facturación, para que los clientes puedan facturar en linea con su ticket antes del corte
  del mes" — the request moves from "fix the message" to "decouple the sale from the invoice".
- **L5** — "explicame como quedaria el flujo de la venta y si es lo mas adecuado", then "si" to starting the
  two tasks this branch writes and leaving the rest as this proposal.
- **L6** — "esta bien sin la fila" — the general customer is **not** a `customers` row: `S6` is answered by the
  counter sale keeping `customer_id = NULL`, and the reasoning is the section above. No task changes, because
  no task ever added one.
- **L7** — The three decisions `T3` is written against, quoted verbatim: what the request carries is "Cliente
  existente o datos inline (recomendado)"; the disagreement case is "Sólo aplica a ventas sin cliente"; and
  inline facts "Se crea el cliente también". The third is why `T3` writes to `customers` at issue time: a
  `Completed` sale cannot gain a `customer_id` (`SalesOrderService.java:343`), so the row exists for the next
  sale while the document carries the snapshot.
- **L8** — The three `T4` decisions, quoted verbatim: who stamps is "El cliente, sin sesión, con su token";
  what the token exposes was asked back as "que recomiendas?" and the recommendation is **the token alone**, with
  a 256-bit secret, a public summary that carries **no line items** and the rate limiter over the path — because
  the second factor this record first offered ("the exact amount") is printed on the ticket, so it proves nothing;
  and the existing sales get no token: "todavia no existen ventas".
- **L9** — The mechanism, decided from measurement rather than preference: an unauthenticated request has no
  `Jwt`, so `TenantScopeFilter` sets no scope (`TenantScopeFilter.java:134-145`) and every armed table answers
  zero rows (`V52:141-142`, `:152-153`) — the read would look like an empty database, not an error. There is no
  `SECURITY DEFINER` anywhere in the tree and two migrations fail on one (`V61:951`, `V100:538`), so the tenant
  travels in the **path** and the service opens its own scope from it: `sales_orders` stays armed, the token is
  the credential, and the only thing a caller can reach is the sale whose token they already hold. The rejected
  alternative is a global ticket table, which would have to be exempted from the RLS inventory — a security row
  nobody should open for convenience.
- **L10** — What `T4a`'s independent verification left open, recorded instead of silently fixed. **(a) The database
  does not enforce token immutability**: `V116` adds no trigger, so the only thing that stops a second writer is
  the absence of a setter in Java — a convention, not a guarantee, and a trigger over an armed table is a larger
  decision than this unit. **(b) `sales_orders` is not in `TenantPoliciesIntegrationTest`'s frozen inventory of
  armed tables**, so that suite is not evidence of this table's arming; the arming itself is asserted elsewhere
  (`SalesOrderStatusHistoryMigrationIntegrationTest`) and `V116` touches no policy statement, but the gap in the
  inventory is real and predates this unit. **(c) The 128-vs-256 bit slip was mine**: `L8` said 128 while
  `ClaimToken.SECRET_BYTES = 32` is 256, and the code is the authority; both the record and `V116` now say 256.
- **L11** — The three `T8` decisions, quoted verbatim: what the QR encodes is "Link a /factura/{empresa}/{token}";
  where it is generated is "En el backend, el API entrega el QR"; and where it prints is "Automático al cobrar".
  The first two are printed facts — changing the URL shape or the QR's author invalidates every ticket already
  handed over — and the third is accepted with its consequence stated in the contract above: `window.print()`
  opens the dialog on a normal browser, so "automatic" means the dialog appears without a click, not that paper
  comes out silently.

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
| T4 | S5 | **Deferred.** A ticket the customer can act on: a non-guessable token on the printed ticket plus a lookup that resolves it, because `findByOrderNumber` has no caller and printing has no surface | not written: depends on T3, and adds a public read |
| T5 | S5 | **Deferred.** The cut-off window: a per-company period and cut-off date the refusal can name, deterministic and auditable, never `now()` | not written: depends on T3 |
| T6 | S5 | **Deferred.** The monthly global invoice: a new `source_type` (today `V108:84` admits `SALES_ORDER` only) and an aggregate document per period | not written: depends on T5 and on how many tickets go unclaimed |
| T7 | S2 | **Deferred.** Delete `onSave` and its 14 spec call sites; the header's only write path is T1's. Kept out of this slice because removing a path 14 cases exercise is a review slice of its own | not written |

**Slice boundaries.** The four commits this record travels in are the contract (`FiscalReceiverRequest`, its three refusals, the scoped RFC lookup and the inline creation), the writer (`FiscalDocumentSnapshotWriter` and its suite), the endpoint (`FiscalDocumentController` and the HTTP suite) and this record. Each one builds alone. Together they are ~1500 authored lines, well past the ~400 the review budget names, and the cuts are commits **inside one pull request** rather than a chain: the four are one behavior, and a chain is for units independent of each other (`CONTRIBUTING.md` §3). The size is stated here so the reviewer meets it as a decision and not as a surprise.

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

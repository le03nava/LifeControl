# ODD feature: sale-receiver-at-issue

**Repository**: LifeControl — `life-control-app-angular` (the sale screen's header write and the fiscal panel's receiver read); `T3`–`T6` also touch `life-control-api` · `odd/tasks/`
**Worktree**: `~/workspace/LifeControl-worktrees/fix-sales-receiver-persistence`
**Status**: implemented — `T1` and `T2` are this branch's content: the receiver an operator picks on an existing sale is written to that sale, and the fiscal panel re-reads the receiver the sale states instead of reading it once at mount, so the gap it reports is the sale's own state and no longer a form value the server never saw. `T3`–`T6` are **deferred**, each with its reason in the task table: `T3` (the receiver entering at issue) is the unit that makes a counter sale invoiceable at all, and it changes a contract plus a write that cannot be undone; `T4`–`T6` depend on `T3`, and `T6` additionally on a measurement — how many tickets are actually claimed — that no run has produced. `T7` is deferred because deleting a path 14 spec call sites exercise is its own review slice.
**Created**: 2026-12-01 · **Risk**: none — no migration, no endpoint, no field and no credential. The two files changed (`sales-order-edit.ts`, `fiscal-document-panel.ts`) have exactly one consumer, the sale screen itself, and the write reuses the existing `PUT /api/sales-orders/{id}`; nothing a request did not name shares them.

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
| T3 | S1, S4 | **Deferred.** The receiver enters at issue: `FiscalDocumentIssueRequest` gains the receiver (an existing `customerId` or the five facts) and `FiscalDocumentSnapshotWriter` uses it instead of `requireReceiver(sale)`. Needs a rule for the disagreement case — the request wins and the divergence is recorded, never ignored | not written: it changes a `POST` contract and a write `V108:244-247` makes append-only |
| T4 | S5 | **Deferred.** A ticket the customer can act on: a non-guessable token on the printed ticket plus a lookup that resolves it, because `findByOrderNumber` has no caller and printing has no surface | not written: depends on T3, and adds a public read |
| T5 | S5 | **Deferred.** The cut-off window: a per-company period and cut-off date the refusal can name, deterministic and auditable, never `now()` | not written: depends on T3 |
| T6 | S5 | **Deferred.** The monthly global invoice: a new `source_type` (today `V108:84` admits `SALES_ORDER` only) and an aggregate document per period | not written: depends on T5 and on how many tickets go unclaimed |
| T7 | S2 | **Deferred.** Delete `onSave` and its 14 spec call sites; the header's only write path is T1's. Kept out of this slice because removing a path 14 cases exercise is a review slice of its own | not written |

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

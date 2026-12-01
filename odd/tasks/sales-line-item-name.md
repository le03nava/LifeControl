# The sales line states the article it sold, and the ticket shows it

**Status**: implemented — the line states the article's names, short name and variant mode when it is written, and
the ticket's Variant cell composes them from that snapshot. Nothing in this record is deferred; the second column
the same request mentioned was never specified past its first word (L1) and is not part of it.
**Created**: 2026-11-30 · **Risk**: item 3 — the change drops `insertable = false` from two existing columns and
adds two, so every writer of `sales_order_items` reaches the migrated schema.
**Issue**: #1059

## Specs

- **S1** — `cuando el tipo de ariculo es simple debe mostraar el nombre corto`. A `SIMPLE` product's line shows
  the product's **short name** in the Variant cell, with no variant name appended.
- **S2** — `si tiene variantes debe mostrar el nombre corto mas la variante`. A `MULTI` product's line shows the
  **short name plus the variant name**.
- **S3** — `tambien revisa si se tiene que guardar el nombre en las lineas del ticket`, answered by the decision
  that follows it: the line **states** what it sold — product name, variant name, product short name and variant
  mode — when the row is created, and a later catalog rename does not restate it.
- **S4** — `al escanear un articulo no se muestra informacion en la columna de Variant y tdas las demas si`. A line
  added by scanning a barcode and a line added by picking the article from the search both show it, and both keep
  showing it after reloading the order.
- **S5** — ADR-0002 decision 4: the frozen names are also what the CFDI line description reads, so it stops falling
  back to the live catalog.
- **S6** — agent decision, stated so it is reviewable: a blank or missing short name falls back to the full product
  name, and the two halves are joined with ` · ` (`shortName · variantName`).

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S3 | `V115`: two nullable snapshot columns on `sales_order_items`, the backfill from the catalog inside the `NO FORCE` window `V81` establishes, its self-check, the closed-window check and the column comments | `V115__sales_order_item_article_snapshot.sql` |
| T2 | S3 | `SalesOrderItem`: the two name snapshots become writable, the two new ones are mapped, with getters and one `stateArticle(...)` that states the four together | `SalesOrderItem.java` |
| T3 | S3 | the line writer's per-line projection carries the article's names and mode, so the statement it already runs answers all of it | `ProductVariantRepository.findLineArticleByVariantId` + `LineArticleView`; purchases keep `findProductTaxCodeByVariantId` untouched |
| T4 | S1, S2, S6 | `SalesOrderService`: the three creation sites state the snapshot, the two variant moves re-state it, and the response composes `productVariantName` | `SalesOrderServiceTest` 126 tests green; `SalesOrderControllerTest` 42 |
| T5 | S5 | `FiscalDocumentSnapshotWriter.describe`'s comment says what is true now: the fallback survives for rows no path of this service wrote | `FiscalDocumentSnapshotWriter.java` |
| T6 | S1, S2, S3, S4 | backend tests: composition per mode, the short-name fallback, the snapshot stated on create and on `PUT` replace, not rewritten on a quantity edit, re-stated on a variant move, and the migration's backfill and closed window | `SalesOrderIntegrationTest` 75 tests and `SalesOrderItemArticleSnapshotMigrationIntegrationTest` 3 tests green; whole module `./gradlew test` 1198 suites / 5295 tests / 0 failures |
| T7 | S4 | Angular: the Variant cell renders what the API sends, and the line carries the name the server stated | `sales-order-item-table.spec.ts`, `sales-order-edit.spec.ts`; 2 files / 122 tests green; `npm run test:coverage:check` inside thresholds (statements 87.27%, branches 86.60%, functions 81.42%, lines 90.13%) |

## Log

- **L1** (2026-11-30) — `puerdes revisar en el modulo de ventas al escanear un articulo no se muestra informacion en
  la columna de Variant y tdas las demas si, ademas quiero agregar otra columna para que se muestre la ...` (the
  request arrived truncated at that point; the missing second column is **not** part of this record).
- **L2** (2026-11-30) — `cuando el tipo de ariculo es simple debe mostraar el nombre corto y si tiene variantes debe
  mostrar el nombre corto mas la variante`.
- **L3** (2026-11-30) — `tambien revisa si se tiene que guardar el nombre en las lineas del ticket`.
- **L4** (2026-11-30) — decision: *Congelarlos en la línea (migración nueva)*. The two new snapshot columns are added
  by migration and backfilled from the catalog, rather than resolved with a per-row join when the order is read.
- **L5** (2026-11-30) — evidence that L3 was not open: `V81:182-184` states the column's purpose in the schema
  (*"A rename or a deletion in products must not restate a document that was already closed"*), ADR-0002 decision 4
  (`docs/adr/0002-money-first-class.md:84`) requires the line to snapshot *"the product/variant names"*, and
  `odd/tasks/money-first-class.md:1009-1015` records the missing writer as deferred with its owner named. The
  snapshot must stay the **full** name, because `FiscalDocumentSnapshotWriter.describe` reads it for the CFDI line
  description; a short name there would degrade a fiscal document, which is why the short name and the mode travel
  as their own columns instead.
- **L6** (2026-11-30) — issue #1059 filed from the template's fields and approved, so the work has a linked issue.
- **L7** (2026-11-30) — the Angular half runs through `ng test`, not a bare `vitest run`: this project drives the
  vitest runner from `angular.json` (`runner: vitest`, `runnerConfig: src/test-timeouts.ts`), and an invocation
  without that config fails to resolve the `@app/*` aliases before any test runs. The focused command that works is
  `npx ng test --no-watch --coverage=false --include '<path>/**/*.spec.ts'`. Issue #1059's criterion was corrected to
  say so.
- **L8** (2026-11-30) — the module gate: `./gradlew test` reports 1198 suites, 5295 tests, 0 failures, 0 errors, 0
  skipped. `spotlessCheck` refused the new migration test as written and `spotlessApply` was run before the gate was
  re-read, which is the same pair `CONTRIBUTING.md` documents for a formatting refusal.
- **L9** (2026-11-30) — slice boundaries, recorded because the unit is larger than the review budget: the branch
  carries four commits, `V115` + entity + projection, then service + DTO + fiscal comment + backend tests, then the
  Angular assertions, then this record. The split is by fact and not by size: the second commit cannot be separated
  from its tests without leaving a commit whose suite is red, so it carries both. Which delivery shape that becomes
  at publish time — one pull request, or slices — is decided there and not here, and this record travels in
  whichever carries the work.

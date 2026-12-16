# LugarExpedicion derived from the store (issue #1114)

**Repository**: `le03nava/LifeControl` · **Branch**: `feat/lugar-expedicion-from-store`
**Status**: implemented — issue #1114: the store declares its own fiscal postal code, the snapshot freezes it as `LugarExpedicion`, and a store that declares none keeps producing today's document. What remains: the sandbox stamp of an 8% document from a frontier store needs the maintainer's CSD and a Solución Factible sandbox run that no script or credential reachable from this session provides. Nothing else is deferred.
**Created**: 2026-12-15 · **Risk**: high — changes the source of the frozen `fiscal_document.lugar_expedicion` that the authority cross-checks, and the generic-receiver domicile check that compares against it.

## Specs

- **S1** (issue #1114, Problem, verbatim): "The tax rate resolves per store: store, then zone, then region, then `tax_rate.company_region_id`. The declared place of issue resolves per company: `companies.fiscal_zip_code`. The authority cross-checks that pair, so a company whose fiscal domicile sits outside the Franja Fronteriza can never stamp a frontier rate even when the sale happens inside it. An observed sandbox rejection states "[Error #CFDI40999] ... El código postal ... del lugar de expedición no aplica para el uso del estímulo fiscal del 8% de IVA."

  Today the regional tax axis and the place-of-issue axis disagree by construction: the first was made regional, the second stayed at the company."
- **S2** (issue #1114, Expected outcome, verbatim): "A document stamped from a store in a frontier region declares that store's postal code as `LugarExpedicion`, and its 8% line is accepted by the authority. A company that states no store-level place of issue keeps producing exactly today's documents, and the chosen rule is written down as an ADR before implementation."
- **S3** (issue #1114, Acceptance criteria, verbatim):
  - "A differential check proves every document produced without store-level data is byte-identical to the base revision, including the 16% path."
  - "An XML test asserts the store-derived place of issue for a frontier store."
  - "An ADR records the decision and its alternatives."
  - "A sandbox stamp of an 8% document from a frontier store is accepted."
- **S4** (issue #1114, Non-goals, verbatim): "Changing the tax resolver or the region model, re-stamping or re-deriving historical documents, and deciding the place of issue per document when no store is named."
- **S5** (maintainer's chosen rule, this session, verbatim): "Columna fiscal propia en la tienda" — "`company_stores.fiscal_zip_code VARCHAR(5)` nullable con CHECK de 5 dígitos (espeja compañía y cliente, V102/V107). Si la tienda no la declara, cae a `companies.fiscal_zip_code` y el documento sale idéntico a hoy. Requiere migración V119 + DTOs de tienda en el API."
- **S6** (store validation message, mirroring `CompanyRequest.fiscalZipCode`): "fiscalZipCode must be five digits (SAT postal code)"

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S3 | `docs/adr/0009-store-place-of-issue.md` records the rule and its rejected alternatives; indexed in `docs/adr/README.md` | `docs/adr/0009-store-place-of-issue.md`; patch-id `3810afced607f7ad942824e43991505467745c3c` |
| T2 | S5, S6 | Migration `V119` adds nullable `company_stores.fiscal_zip_code VARCHAR(5)` with a 5-digit CHECK; `CompanyStore`, its DTOs and service carry and validate the field | `V119__company_stores_fiscal_zip_code.sql`; patch-id `676c6c13414b31256308863aa5d7ec2b4d998963`; suite `CompanyStoreFiscalZipCodeIntegrationTest`, 4 tests green |
| T3 | S1, S2 | Snapshot freezes the store's declared zip as `lugar_expedicion`, falling back to the company zip; the generic-receiver domicile check compares against that effective place of issue | `FiscalDocumentSnapshotWriter.effectivePlaceOfIssue`; patch-id `be5b76ce05b1fe62da6a610c8690ccec119f7e17`; `FiscalPlaceOfIssueIntegrationTest` 4 + `FiscalDocumentSnapshotWriterIntegrationTest` 37 + `FiscalCfdiXmlBuilderIntegrationTest` 7 + `FiscalDocumentIssueHttpIntegrationTest` green |
| T4 | S3 | XML test asserts the store-derived place of issue for a frontier store (`LugarExpedicion="22000"`); fallback test proves the document without store-level data keeps the company zip | `FiscalPlaceOfIssueIntegrationTest` XML case; existing `FiscalCfdiXmlBuilderIntegrationTest` case asserting `ISSUER_ZIP` untouched and green |
| T5 | S3 | Differential check of base revision vs branch for documents without store-level data, 16% path included, run against a base copy in a temp dir | see L6: empty normalized diff, `lugar_expedicion=06700` / `LugarExpedicion="06700"` / `TasaOCuota="0.160000"` identical in both dumps |
| T6 | S2, S3 | Record final, `AGENTS.md` section, gates (`spotlessCheck`, `spotbugsMain`, `test`) | this record |

## Log

- **L1** (2026-12-15, maintainer request, verbatim): "dale al 1114"
- **L2**: Issue #1114 approved by direct maintainer instruction; `status:approved` applied and read back from the issue: `["enhancement","status:approved"]`.
- **L3** (2026-12-15, maintainer choice, verbatim): "Columna fiscal propia en la tienda" — "`company_stores.fiscal_zip_code VARCHAR(5)` nullable con CHECK de 5 dígitos (espeja compañía y cliente, V102/V107). Si la tienda no la declara, cae a `companies.fiscal_zip_code` y el documento sale idéntico a hoy. Requiere migración V119 + DTOs de tienda en el API."
- **L4**: Exploration of the tree (fiscal snapshot writer, store chain, ADRs) recorded the evidence the specs rest on: `fiscal_document.lugar_expedicion` comes from `FiscalDocumentSnapshotWriter.writeDocument` (`life-control-api/src/main/java/com/lifecontrol/api/fiscal/service/FiscalDocumentSnapshotWriter.java:921`); the generic-receiver check compares against `company.getFiscalZipCode()` (`:741-748`); the store carries `address_id` only (`V1__baseline_schema.sql:126-138`).
- **L5a** (2026-12-15): slice boundary — the branch carries three commits (ADR slice patch-id `3810afced607f7ad942824e43991505467745c3c`; store slice patch-id `676c6c13414b31256308863aa5d7ec2b4d998963`; fiscal slice patch-id `be5b76ce05b1fe62da6a610c8690ccec119f7e17`), 962 authored changed lines in total. Delivery shape when publishing: chained slices, not one PR.
- **L5**: The sandbox stamp (S3, fourth criterion) is not reachable from this session: no documented sandbox procedure exists in the repo and `docker/secrets/` is blocked by the harness safety policy. Recorded as remaining work for the maintainer.
- **L6** (2026-12-15, T5 differential): base `5f5b16cb` copied with `git archive` into a temp dir; the identical probe (`FiscalDocumentSeed.aCompletedSaleWithAFiscalProfile()`, sale lines at 16% IVA, store with `fiscal_zip_code IS NULL`, `CfdiXmlBuilder` with the fixed `SEAL`/`FECHA`) ran in base and branch, dumping the `fiscal_document` row, its lines and the rendered XML. Base run exit 0, branch run exit 0; after normalizing only fixture-random values (UUIDs → `<uuid>`, `created_at` → `<ts>`, random company suffix in `RFC…` → `RFC<suffix>`) `diff -u` was empty. Evidence in both dumps: `lugar_expedicion=06700`, `LugarExpedicion="06700"`, `tasa_o_cuota=0.160000`, `TasaOCuota="0.160000"`. The probe was never committed and the temp dir was removed.

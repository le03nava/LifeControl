# ADR 0009 — The store declares its own place of issue

- **Status**: accepted
- **Date**: 2026-12-15
- **Accepted**: 2026-12-15, by the maintainer, who chose this rule over the store's address zip in the session that opened issue #1114
- **Decision id**: ADR-0009, written from issue #1114 (the CFDI40999 rejection of a frontier rate)
- **Depends on**: ADR-0007 (the fiscal document and its frozen snapshot), ADR-0002 (money first-class, including the regional tax-rate axis of `V95__tax_rate_company_region.sql`)
- **Blocks**: nothing
- **Replaces**: nothing

## Context

The regional tax axis and the place-of-issue axis disagree by construction. Issue #1114 is that disagreement,
and the evidence is:

| # | Evidence | What it means |
| --- | --- | --- |
| 1 | `tax_rate.company_region_id` (`V95__tax_rate_company_region.sql`) and the resolver `TaxRateService.resolve(companyId, taxCode, companyRegionId, documentDate)`: the rate resolves per **store** — `company_stores.company_zone_id` → `company_zones.company_region_id` → `tax_rate.company_region_id` | A sale from a store in a region with its own rate already freezes that rate on the line |
| 2 | `fiscal_document.lugar_expedicion VARCHAR(5) NOT NULL` (`V109__fiscal_document_snapshot.sql:128`) is frozen at snapshot time from `companies.fiscal_zip_code` (`FiscalDocumentSnapshotWriter.writeDocument`, `life-control-api/src/main/java/com/lifecontrol/api/fiscal/service/FiscalDocumentSnapshotWriter.java:921`), and `CfdiXmlBuilder.render` writes it verbatim | The document declares a place of issue that belongs to the company, not to the store that sold |
| 3 | A stamp was refused with `301` + `[Error #CFDI40999]`: "El código postal no corresponde a Franja Fronteriza. El código postal 06600 del lugar de expedición no aplica para el uso del estímulo fiscal del 8% de IVA" | The authority cross-checks the pair (`LugarExpedicion` against the 8% stimulus), so a company domiciled outside the frontier can never stamp a frontier rate, even selling inside it |
| 4 | `companies.fiscal_zip_code VARCHAR(5)` with a five-digit named `CHECK` (`V102__company_fiscal_identity.sql:52`) and `customers.fiscal_zip_code VARCHAR(5)` with the same shape (`V107__customer_fiscal_profile.sql:27`) | In this tree a fiscal postal code is always **its own column**, never an address field: a company and a customer both keep an address and a fiscal zip apart |
| 5 | `company_stores` carries `address_id` → `addresses.zip_code VARCHAR(20)` (`V1__baseline_schema.sql:126-138`, `:31`), a free-form column with no five-digit check | The store's postal code today is a shipping address, not a fiscal declaration |
| 6 | The generic-receiver domicile refusal compares `DomicilioFiscalReceptor` against `company.getFiscalZipCode()` (`FiscalDocumentSnapshotWriter.java:741-748`, issue #1112) | A second rule reads the same issuer zip as "the" place of issue; moving the place of issue without it would make the two rules contradict |

## Decision

**A company store may declare its own fiscal postal code, and the document derived from a sale freezes it as
`LugarExpedicion`.**

The rule, in one place, is the *effective place of issue* of a sale-derived fiscal document:

1. When the sale's store declares `company_stores.fiscal_zip_code`, that zip is the effective place of issue.
2. When the store declares none — or the sale names no store — the effective place of issue is
   `companies.fiscal_zip_code`, exactly as today.
3. The snapshot freezes the effective place of issue into `fiscal_document.lugar_expedicion`; the XML renders
   the frozen column and never re-derives it.
4. The generic-receiver domicile refusal compares against the effective place of issue, because that is the
   column the authority compares `DomicilioFiscalReceptor` with.

## Schema

`V119__company_stores_fiscal_zip_code.sql`:

```sql
ALTER TABLE company_stores ADD COLUMN fiscal_zip_code VARCHAR(5);

ALTER TABLE company_stores
    ADD CONSTRAINT ck_company_stores_fiscal_zip_code
    CHECK (fiscal_zip_code IS NULL OR fiscal_zip_code ~ '^[0-9]{5}$');
```

Nullable, no default, no backfill: `NULL` means "this store declares no place of issue of its own" and is the
state every existing row starts in. The constraint is the same expression `V102` uses for
`companies.fiscal_zip_code`, so the database — not the form — is the last word on the format. No new column is
added to `fiscal_document`: the document already freezes the value it states, and the store is reachable from
the sale it names.

## Invariants (each one testable)

| # | Invariant | Enforced by |
| --- | --- | --- |
| P1 | A store's fiscal zip is five digits or absent | The named `CHECK` on `company_stores.fiscal_zip_code` |
| P2 | A document whose sale's store declares a zip states **that** zip as `LugarExpedicion`, in the row and in the XML | Snapshot test + XML test with a store zip that differs from the company's |
| P3 | A document whose store declares none (or whose sale names no store) states the company's zip, byte-identical to before | Fallback test + the differential check of issue #1114 |
| P4 | The generic-receiver domicile refusal compares `DomicilioFiscalReceptor` against the effective place of issue | Snapshot test: receiver zip equals the store zip and differs from the company zip is accepted |
| P5 | No stored fiscal document is rewritten by this change | No `UPDATE` of `fiscal_document` in the migration; the frozen snapshot stays what it is |

## Migration from the current tree

One slice, no data window: `V119` adds a nullable column and a `CHECK` that accepts every existing row
because every existing row is `NULL`. From that moment:

- Every document already created keeps its frozen `lugar_expedicion`; nothing is re-derived or re-stamped
  (issue #1114 non-goal).
- Every store that never declares the field produces the same document bytes as the base revision on both the
  16% and the 8% path.
- The field is written through the existing store endpoints (`POST`/`PUT
  /api/companies/{companyId}/countries/{companyCountryId}/regions/{regionId}/zones/{zoneId}/stores`), with the
  same validation message `companies` and `customers` use: `fiscalZipCode must be five digits (SAT postal code)`.
- An operator who wants a frontier rate stampable declares the frontier zip on the store that sells in the
  frontier. No catalog of postal codes is added here: the authority validates the pair at stamp time.

## Rejected alternatives

- **Derive the place of issue from the store's address zip** (`company_stores.address_id` →
  `addresses.zip_code`). Rejected: it is a free-form `VARCHAR(20)` with no fiscal check, it is an address a
  clerk maintains for shipping, and changing it would silently change where new documents are deemed issued.
  The tree already keeps a fiscal zip as its own column on companies and customers (evidence rows 4 and 5).
- **Derive it from the store's zone or region.** Rejected: a region spans many postal codes and the authority
  checks the postal code, not the region. The region is the tax-resolution axis; making it carry a postal code
  would put two meanings in one row.
- **Accept a per-document place of issue in the stamp request.** Rejected: the issue names this case as a
  non-goal, and a client-chosen fiscal fact on a document the authority witnesses is a value the server would
  be repeating rather than deriving.
- **Give the tax resolver back the company axis.** Rejected: issue #1114 non-goal, and the store axis is the
  answer the frontier rate needed.

## Out of scope, named

- No screen for the field in the Angular app: the issue's affected component is `life-control-api`, so the
  field travels through the store endpoints and no store form changes here.
- No postal-code catalog, frontier-zone table or SAT validation of the pair: the PAC remains the validator.
- No re-stamp or re-derivation of historical documents.
- No change to purchases: fiscal documents are derived from sales orders only.

## Consequences

- A store that declares a zip becomes the source of the place of issue for its new documents; every other store
  keeps behaving exactly as today.
- Because the zip is declared per store and not per company, one company can issue from a frontier store and a
  non-frontier store with the right `LugarExpedicion` each, which is what makes the 8% rate stampable at all.
- Changing a store's zip changes only documents created afterwards; frozen documents are already written.
- The domicile check for a generic receiver now follows the store's zip when the store declares one; a receiver
  whose zip matches the company but not the store is refused, which is the pair the authority checks.

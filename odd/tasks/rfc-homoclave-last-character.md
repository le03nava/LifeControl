# ODD feature: rfc-homoclave-last-character

**Repository**: LifeControl — `life-control-api` (the boundary) and the one Angular form that mirrors it
**Branch**: `fix/rfc-homoclave-last-character`, cut from `origin/main @ 108aa84c` and fast-forwarded to `origin/main @ 289c97d9` before the gate
**Status**: implemented — issue #1111: `@ValidRFC` accepted a third homoclave character that is neither a digit nor `A`, which the authority refuses with `CFDI40143` ("Un RFC solamente puede terminar con un dígito o la letra A"), so a value that passed the 400 boundary died at the PAC after the document was prepared and the sale charged. What it owes: nothing — the validator's last position is tightened, the four records it backs are proven to answer 400 naming `rfc`, the pattern is pinned as single-source, and the form that mirrors it moved with it. What it deliberately leaves: the `módulo 11` verification digit (`D1`) and the two laxer Angular copies (`D2`).
**Created**: 2026-12-12 · **Risk**: none — the four request records are the ones the issue names, the one Angular consumer that claims to mirror the pattern changes in the same diff so no consumer is left behind, and a regression is caught by the module suite plus a unit test that states every position of the shape. The reading behind the last clause: it is not item 3, because a contract change the issue requests is not one this unit introduces unasked; it is not item 6, because `RFCValidatorTest` fails if the last position loosens again.

## Objective

Refuse at the boundary every RFC the authority would refuse for its last character, so a sale does not reach the PAC with a document that can never be stamped.

## Problem — measured, not assumed

| Fact | Evidence |
| --- | --- |
| The pattern accepts any letter or digit in the last position | `validation/RFCValidator.java:31` → `^[A-ZÑ&]{3,4}\d{6}[A-Za-z0-9]{3}$` |
| Case is folded before matching, so the class is really uppercase | `validation/RFCValidator.java:38` → `value.toUpperCase()` |
| Four request records carry it, so the looseness is everywhere an RFC is typed | `company/dto/CompanyRequest.java:28`, `customer/dto/CustomerRequest.java:45`, `fiscal/dto/FiscalReceiverRequest.java:55`, `supplier/dto/SupplierRequest.java:17` |
| The message names no field, so the 400 body's field name is the only thing that can say `rfc` | `validation/ValidRFC.java:29` |
| The current accept-set encodes the looseness in its own fixtures | `RFCValidatorTest`: `GOML850101XXX`, `ABC850101XXX`, `ÑAÑA850101XXX`, `&A&L850101XXX`, `goml850101xxx` all end in a letter that is not `A` |
| One Angular form states it is this very pattern | `life-control-app-angular/src/features/customers/pages/customer-edit/customer-edit.ts:32-36` |
| Validating an RFC beyond its shape was a written non-goal | `odd/tasks/customers-fiscal-form.md:38`, reversed by this issue |
| The authority's refusal, verbatim | issue #1111: status 301, "[Error #CFDI40143] … Un RFC solamente puede terminar con un dígito o la letra A." |

## Specs

Quoted from issue #1111, verbatim.

**S1** — A unit test on `RFCValidator` proves: a 13-character value ending in Z is invalid; the same ending in A is valid; the same ending in a digit is valid; a 12-character value ending in a digit is valid; null is valid.

**S2** — A test per request record proves the refusal is a 400 naming `rfc`.

**S3** — No second regex is introduced: the four records keep using `@ValidRFC`, and a test fails if a copy appears.

**S4** — The module's full test suite is green.

And the outcome it states: "An RFC whose last character is neither a digit nor the letter A is refused at the boundary with a 400 that names `rfc`, on all four request records, and no row is written. Every value the authority accepts keeps being accepted, and `null` keeps being accepted."

## Decisions

**D1 — the last position only, never `módulo 11`.** The issue asks for the character restriction and nothing else. A verification-digit check is a different rule: it refuses RFCs the authority accepts whenever the check digit was computed over a homoclave that later changed, and no fixture in this tree carries a computable one. It is left out on purpose, and `S1` is read as exactly what it says.

**D2 — the two laxer Angular copies stay as they are.** `company-edit.ts:176` and `supplier-edit.ts:153` use `[A-Za-z0-9]{12,13}` and never claimed to mirror this validator; they are pre-existing divergence, not something this unit introduces. A UI laxer than the server is safe — the server refuses, and the form never invents an acceptance.

## Tasks

| ID | Specs | What | Depends on | Route | Commit |
| --- | --- | --- | --- | --- | --- |
| T1 | S1 | Tighten `RFCValidator.RFC_PATTERN` so the last character is a digit or `A`, with the pattern's javadoc stating why; rewrite `RFCValidatorTest`'s accept-set (its current fixtures end in letters the new rule refuses) and add the five cases `S1` enumerates | — | inline | `fix(validation)` |
| T2 | S2 | One test per request record proving a 400 naming `rfc`: `CompanyRequest`, `CustomerRequest`, `SupplierRequest`, `FiscalReceiverRequest` | T1 | inline | `fix(validation)` |
| T3 | S3 | A test that fails if the RFC pattern literal appears outside `RFCValidator` in the module, and that the four records still carry `@ValidRFC` | T1 | inline | `fix(validation)` |
| T4 | S1 | The Angular form that states it mirrors `RFCValidator.RFC_PATTERN` moves with it (pattern and comment), so the form cannot accept what the boundary now refuses | T1 | inline | `fix(validation)` |
| T5 | S4 | `./gradlew test` for the module, plus `spotlessCheck spotbugsMain`; fixtures across the suite that end an RFC in a letter other than `A` are updated, not the rule weakened | T1, T2, T3 | inline | `fix(validation)` |

## Log

**L1** — the operator's request, verbatim: «dale con el 1111».

**L2** — 2026-12-12: the scope question this record's `D1` answers was raised before the issue was picked, and the issue's own acceptance criteria settle it — they enumerate the last-position cases and say nothing about a verification digit. No human decision was left open, so the unit started on the spec as written.

**L3** — 2026-12-12: `odd/tasks/customers-fiscal-form.md:38` declared validating an RFC beyond its shape a non-goal. This issue reverses it for exactly one position, and this record is the reversal's provenance. The sentence in that record is historical evidence and is not rewritten.

**L4** — 2026-12-12, the gate and what it named. The first full run was red in the one place `T5` predicted: four nested classes of `CompanyRequestValidationTest` fed `GOML850101XXX` / `ABC850101XXX` to `Validator`, so fifteen fixtures stated the old latitude. They were rewritten to `XXA` — the rule was not weakened — and `invalidRfc_HasViolation` kept `INVALID123`, which is invalid for a reason that is not this position. `spotlessCheck` then named the five test files of the unit and `spotlessApply` formatted them, with the observable result stated rather than assumed: `./gradlew test spotlessCheck spotbugsMain` finished `BUILD SUCCESSFUL` in one run over **5,420 tests, 0 failures, 0 errors, 0 skipped**. On the Angular side `npm run lint` was clean and `ng test --no-watch` green, and the run is the one that proved two more statements of the old pattern had to move: `customer-form.spec.ts:62`, a third Angular mirror `D2` does not name, and `life-control-api/AGENTS.md`'s description of `@ValidRFC`, which still said "3 alphanumeric". Both now state the last position, and neither is a second authority over it — the spec's group is a fixture and the `AGENTS.md` line is prose.

**L5** — A command that looks like the gate and is not: `npx vitest run <spec>` resolves no `@features/*` alias, because the alias lives in the Angular builder's configuration, so the same spec that passes under `ng test` fails there with `Cannot find package '@features/countries/data/country.service'`. Nothing about the unit was wrong; the runner was. The gate for this module is `npm test -- --no-watch`, and a targeted run has to go through it too.

**L6** — Delivery shape, decided rather than defaulted: **one pull request with two commits** — `fix(validation)` with the rule, the tests, the form mirror and the `AGENTS.md` line, and then this record. The unit is 687 authored lines, past the advisory ~400, and it still ships as one review because `CONTRIBUTING.md` §3 states that slices are commits inside one pull request and a chain is for units independent of each other. The validator, the four records' 400s, the single-source pin and the form mirror are one behavior: splitting them would ship either a rule without the tests that prove it or a pull request whose diff is one line of regex. Most of the count is test code, which that section counts but reviews by its assertions.

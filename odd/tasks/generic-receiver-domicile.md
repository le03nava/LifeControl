# ODD feature: generic-receiver-domicile

**Repository**: LifeControl — `life-control-api` (the fiscal boundary)
**Branch**: `fix/generic-receiver-domicile`, cut from `origin/main @ 001c394f`
**Status**: implemented — issue #1112: nothing compared the receiver's fiscal postal code with the issuer's place of issue, so a generic receiver (`XAXX010101000` / `XEXX010101000`) whose `customers.fiscal_zip_code` differs from `companies.fiscal_zip_code` passed every local check and died at the PAC with `CFDI40149`. What it owes: nothing — the mismatch is refused with a 400 naming both values and both origins before any provider call, the matching pair still stamps, a non-generic receiver is untouched, and the generic-RFC fact has one owner pinned by a test. What it deliberately leaves: the `Comprobante:InformacionGlobal` node (#1113) and deriving `LugarExpedicion` from the store (#1114).
**Created**: 2026-12-12 · **Risk**: none — one new refusal inside the snapshot writer; no stored data, no contract others consume (the refusal is the change the issue asks for), and a regression is caught by the module suite plus the new tests that state both sides of the equality.

## Objective

Refuse at issue, with a 400 that names both values, a generic receiver whose fiscal postal code contradicts the company's place of issue, so no document that can never be stamped reaches the authority.

## Problem — measured, not assumed

| Fact | Evidence |
| --- | --- |
| The receiver zip comes from the customer row | `fiscal/service/FiscalDocumentSnapshotWriter.java:880` → `document.setReceptorZipCode(customer.getFiscalZipCode())` |
| The place of issue comes from the company row, independently | `fiscal/service/FiscalDocumentSnapshotWriter.java:885` → `document.setLugarExpedicion(company.getFiscalZipCode())` |
| No comparison exists anywhere in the fiscal package | grep for `receptorZipCode\|lugarExpedicion` hits only the entity and a class javadoc |
| Profile validation is all-or-nothing presence, never cross-field | `fiscal/service/FiscalDocumentSnapshotWriter.java:655-662` (`requireCompleteReceiver`) |
| `PersonaFiscal` has no branch for the generic RFCs by design | `fiscal/model/PersonaFiscal.java:20-21,40` |
| The authority's refusal, verbatim | issue #1112: "[Error #CFDI40149] El campo DomicilioFiscalReceptor, no es igual al valor del campo LugarExpedicion." |
| `IllegalArgumentException` renders as 400 with its message | `common/exception/GlobalExceptionHandler.java:109-112` |

## Specs

Quoted from issue #1112, verbatim.

**S1** — Issuing for a sale whose customer is `XAXX010101000` with a fiscal postal code different from the company's place of issue answers 400 naming both values, and writes no fiscal document row.

**S2** — The same sale with the two values equal proceeds to the provider.

**S3** — A non-generic receiver whose postal code differs from the place of issue is untouched.

**S4** — The rule lives in one place and a test fails if a second copy appears.

## Decisions

**D1 — the generic RFC pair has one owner, not a constant in `PersonaFiscal`.** That class states in its javadoc that no constant and no branch exists for "público en general" and it maps by RFC length only; adding the pair there would contradict the sentence this tree already ships. The pair lives in one named holder beside the rule, and a source-scan test modeled on `validation/RfcShapeSingleSourceTest` fails if either literal appears outside it.

**D2 — a new `IllegalArgumentException` subclass, not a reuse.** `FiscalReceiverContradictionException` is request-vs-sale and `FiscalReceiverShapeInvalidException` is request shape; neither domain is "the sale's receiver vs the company". A new sibling in `fiscal/exception` inherits the same 400 path through `handleBadRequest` with no new mapping.

**D3 — only the two generic RFCs, only the postal code.** The equality is what `CFDI40149` names; a non-generic receiver keeps its own domicile (`S3`), and no other fiscal fact is compared here.

## Tasks

| ID | Specs | What | Depends on | Route | Commit |
| --- | --- | --- | --- | --- | --- |
| T1 | S1, S4 | New refusal in `fiscal/exception` (400, message naming both zip values and the columns they come from) and the comparison in `FiscalDocumentSnapshotWriter`, with the generic-RFC pair in a single owner | — | worker | `fix(fiscal)` |
| T2 | S1 | RED-first tests: service-level refusal (exception type + message names both values + `fiscal_document` count zero) and HTTP-level 400 with both values in the body and no row | T1 | worker | `fix(fiscal)` |
| T3 | S2, S3 | Tests: a matching pair reaches the provider; a non-generic receiver with a different postal code still proceeds | T1 | worker | `fix(fiscal)` |
| T4 | S4 | A source-scan test that fails if either generic RFC literal appears in `src/main/java` outside the single owner | T1 | worker | `fix(fiscal)` |
| T5 | S1-S4 | `./gradlew test` for the module plus `spotlessCheck spotbugsMain`; the gate names any failure, never weakens a rule | T1-T4 | worker | `fix(fiscal)` |

## Log

**L1** — the operator's request, verbatim: «que issues de fix estan pendientes_» → «ok dale con 1112 aprueba el issue» → «arranca».

**L2** — 2026-12-12: #1112 was approved after its title was corrected from "accept" to "refuse", because the body and the acceptance criteria demand a 400.

**L3** — 2026-12-12, the gate and what it named. `PersonaFiscal`'s javadoc carried both generic RFC literals (`XAXX010101000`, `XEXX010101000`) while stating that no constant exists for "público en general", so the S4 scan flagged it as a second copy; the javadoc now names the concept instead of repeating the literals, and the exception's own javadoc was reworded for the same reason. Nothing behavioural changed there. Evidence: `cd life-control-api && ./gradlew test --console=plain` → exit 0, `BUILD SUCCESSFUL`, **5,459 tests, 0 failures, 0 errors, 0 skipped** (fiscal suites: `FiscalDocumentIssueHttpIntegrationTest` 17, `FiscalDocumentSnapshotWriterIntegrationTest` 37, `FiscalReceiverDomicileSingleSourceTest` 1); `./gradlew spotlessCheck spotbugsMain` → exit 0 in 15s. A second, independent run of `./gradlew test --tests "com.lifecontrol.api.fiscal.*"` → exit 0 in 3m. RED before the rule existed: the writer case wrote a draft instead of refusing, the HTTP case answered success instead of 400, and the single-source scan named `PersonaFiscal`. The unit shipped as one commit of type `fix(fiscal)`, 325 authored lines with the tests inside it. It is not cited by SHA: a branch commit is not an ancestor of `main`, so the citation proves nothing until the merge, and `odd-citations.test.sh` refuses it (see `L5`).

**L4** — 2026-12-12: the exploration map is one `gentle-ai-explore` report over `FiscalDocumentSnapshotWriter`, the three sibling receiver exceptions and `GlobalExceptionHandler`; the fixtures of the existing suites use `ISSUER_ZIP = "06700"` against `RECEIVER_ZIP = "44100"`, so the new rule cannot break them.

**L5** — 2026-12-14, the guard and what it named. The `PR Label Guard` job failed on `odd-citations.test.sh` with two findings: the branch tree did not pass, and the counts did not partition (`0 absorbed + 1472 ancestors != 1473 cited`). The one unaccounted citation was this record's own `Commit` column: a SHA of this branch is not an ancestor of `origin/main`, so it resolves as an object and reads as evidence while proving nothing. The column now states the commit's type (`fix(fiscal)`) as `odd/tasks/rfc-homoclave-last-character.md` does, and no branch SHA is cited anywhere in this record. The rule is the one `references/feature-records.md` states: a citation proves content (a patch-id or a tree) or is the merge commit, never a branch SHA.

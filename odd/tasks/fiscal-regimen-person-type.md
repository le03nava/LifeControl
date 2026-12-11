# ODD feature: fiscal-regimen-person-type

**Repository**: LifeControl — `life-control-api` (the `fiscal` vocabulary, the two profile services and their suites)
**Branch**: `fix/fiscal-regimen-person-type`, cut from `origin/main` @ `6d823f0b`
**Status**: implemented — a fiscal profile whose regime does not apply to the person type its RFC declares is refused with the `400` that names the field, before any row is written, in both the customer and the company profile. The applicability of the nineteen `c_RegimenFiscal` codes is declared beside the code it belongs to, sourced from the catalogue rather than remembered. Nothing is deferred; the two limitations this unit accepts are named in `D5` and `D6`.
**Created**: 2026-12-11 · **Risk**: item 3 — `RegimenFiscal` is the shared vocabulary of both fiscal profiles and its `CHECK` mirror in `V102`/`V107` is what every writer is validated against, so a wrong applicability value refuses a legal profile at the API while the database keeps accepting it; and item 6, because a guard that only the API enforces leaves a writer that bypasses it caught by the authority instead.

## Specs

**S1** — *The applicability is declared, not inferred.* Each of the nineteen `c_RegimenFiscal` codes states which
person types it applies to, beside the code, in the one place this tree already declares that vocabulary
(`RegimenFiscal`, the enum whose `CHECK` mirror is `V102`/`V107`). No value is derived from a description, a name
or a recollection.

**S2** — *The person type is structural.* The RFC's length states it — 12 characters is a moral person, 13 is a
physical one, which covers the two generic RFCs (`XAXX010101000`, `XEXX010101000`) without a special case. This
half needs no catalogue.

**S3** — *A mismatched pair is refused by name, before the write.* A customer or company profile whose regime does
not apply to the person type its RFC declares is refused with the `400` that carries
`errors: {regimenFiscal: …}`, naming the code and the type — the shape `InvalidReceiverRegimenFiscalException` and
`InvalidRegimenFiscalException` already answer, not a new one. The refusal happens on the profile write, so no
sale, no stamp attempt and no draft are involved.

**S4** — *Nothing that saves today starts failing for a reason this unit does not own.* A profile whose RFC and
regime agree keeps saving, including `610` and `626` for either type; a profile with no RFC or no regime keeps its
current behaviour, because the regime is required to issue and not to sell; and a length that states no type
derives nothing rather than acquiring a new refusal.

**S5** — *The gate passes.* `cd life-control-api && ./gradlew spotlessCheck spotbugsMain test`, with the pair
covered in both directions and the enum's completeness pinned.

## Decisions

| # | Decision | Why |
| --- | --- | --- |
| D1 | The applicability is a nested `Aplica` enum (`FISICA`, `MORAL`, `AMBAS`), not two booleans | `610` and `626` apply to both, so "both" is a state and not two independent flags; `REGIMEN("601", Aplica.MORAL)` reads as the catalogue does and two booleans at the call site do not |
| D2 | The person type comes from the RFC's length only, and any other length derives nothing | The rule the authority applies is exactly that count (12/13), so nothing else is guessed; a malformed RFC is its own defect and refusing it here would refuse profiles that save today (`S4`) |
| D3 | The guard runs in the two services and only when both facts are present | `S1` of `cfdi-fiscal-document.md` makes the regime required to *issue*, not to *sell*: a profile can legitimately hold one and not the other, and the guard must not turn that into a refusal |
| D4 | The refusal is a new factory on each existing `FieldViolationException` subclass, not a new class | The field is the same (`regimenFiscal`), the shape is the same, and the sentence is the only thing that differs — a second class would be a second place the field name can drift |
| D5 | No migration | The database keeps enforcing the *vocabulary* through the named `CHECK`; the *pair* is an API rule, and a writer that bypasses the API is caught by the authority at stamp time. That is the limitation this unit accepts, stated here instead of discovered later |
| D6 | The values are the catalogue's, cross-checked | Two independent published sources agree on all nineteen codes and on the two that apply to both, and their descriptions match the ones this enum already carried — the table is in `L3` so a reviewer can check it without the network |

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S1, S2 | The vocabulary states the applicability: the `Aplica` enum, the nineteen values, the person type derived from the RFC, and the unit test that pins all nineteen | `RegimenFiscal.Aplica` with `aplica()` and `aplicaA(PersonaFiscal)` in `fiscal/model/RegimenFiscal.java`; new `fiscal/model/PersonaFiscal.java` (`ofRfc`, `label`, `labelPlural`, `rfcLength`); `RegimenFiscalTest` pins all nineteen in both directions plus the two `AMBAS`, `PersonaFiscalTest` pins 12, 13, the two generic RFCs, null, blank, 11 and 14. RED: 45 compile errors before the enum carried the applicability (`L4`) |
| T2 | S3 | The guard in both profile services and the two refusal factories | `CustomerService` (create, inline receiver, update) and `CompanyService` (create, update) share one `requireRegimeAppliesTo` over the pair the write leaves behind; `InvalidReceiverRegimenFiscalException.forPersonType` and `InvalidRegimenFiscalException.forPersonType` beside `unknownCode`, so `errors: {regimenFiscal: …}` keeps its shape (`L4`) |
| T3 | S4, S5 | Both directions covered at the HTTP boundary, the unchanged cases pinned, and the gate | `CustomerFiscalProfileHttpIntegrationTest` (26 cases) and `CompanyFiscalIdentityHttpIntegrationTest` (14) state both lengths against `601`/`612`, `610` and `626` for either type, and the update that replaces only the RFC; the unknown-code sentence is unchanged; `spotlessCheck spotbugsMain test` → 5390 tests, 0 failures, `BUILD SUCCESSFUL in 19m 8s` |

## Log

**L1** — the user's request, verbatim:

> ese timbre es de prueba me interesa que los siguientes funcionen

and, when asked where the applicability comes from:

> Traéla del catálogo oficial y yo reviso

**L2** — the measurement that opened this unit, on the dev stack at `6d823f0b`, sale
`06cded19-0762-443c-ac5f-cff3725dead4` (`SO-202612-00007`):

```
301 Error de validaciones adicionales [Error #CFDI40141] La clave del campo RegimenFiscal debe
corresponder con el tipo de persona (fisica o moral). La clave de régimen fiscal "601" no aplica
para personas físicas.
```

Both sides carried the bad pair — `customers.rfc = NAAL870131RHH` (13) with `601`, and
`companies.rfc = NAAL810131RH2` (13) with `601` — and the tree validated only that the code exists
(`CustomerService.java:115`, `:362`; `CompanyService.java:229`, `:384`). Filed as issue #1109. The dev
data was corrected to `612` on both profiles, which is the operator's fiscal decision and not this
unit's.

**L3** — the applicability table, as the catalogue states it, from two independent published sources that
agree on all nineteen codes. Two apply to both types, which is why `D1` is a state and not two flags:

| Code | Física | Moral | Code | Física | Moral |
| --- | --- | --- | --- | --- | --- |
| `601` | No | Sí | `614` | Sí | No |
| `603` | No | Sí | `615` | Sí | No |
| `605` | Sí | No | `616` | Sí | No |
| `606` | Sí | No | `620` | No | Sí |
| `607` | Sí | No | `621` | Sí | No |
| `608` | Sí | No | `622` | No | Sí |
| `610` | Sí | Sí | `623` | No | Sí |
| `611` | Sí | No | `624` | No | Sí |
| `612` | Sí | No | `625` | Sí | No |
| | | | `626` | Sí | Sí |

A consistency check that needs no extra source: `616` is physical-persons-only, and both generic RFCs
are 13 characters — so the "public in general" rule and the length rule agree without a special case
(`S2`).

**L4** — what landed, with each measurement named. Two REDs were observed before the behaviour existed.
The vocabulary first: `./gradlew test --tests 'com.lifecontrol.api.fiscal.model.*'` over the two new test
classes did not compile — 45 errors, because `PersonaFiscal`, `RegimenFiscal.Aplica`, `aplica()` and
`aplicaA(PersonaFiscal)` did not exist yet. Then the guard: with the two `requireRegimeAppliesTo` bodies
short-circuited to the pre-change behaviour, the two owning suites ran 40 tests with **6 failures**, every
one of them the missing refusal — `Status expected:<400> but was:<201>` on the three create-shaped cases
and `was:<200>` on the update — spread over both profiles: a thirteen-character RFC with `601`, a
twelve-character RFC with `612`, and the update that replaces only the RFC against the stored regime. The
other 34 cases passed, which is the `S4` half: nothing that saved before changed behaviour.

The fixture corrections are part of the change and not an afterthought. Both owning suites paired a
thirteen-character RFC with `601` — the customer suite's javadoc even called its thirteen characters
"twelve" — so the customer pair is now `CFP010101AB1` (12) with `601` and `CFPF010101AB1` (13) with `612`,
and the company pair is `CFI010101AB1` (12) with `601` and `CFIS010101AB1` (13) with `612`; the company
update case states `603` instead of `612`, because it exists to prove that a stated code replaces a stored
one and changing the taxpayer's type was never the point. The inline receivers of the fiscal suites were
mismatched in the same way — `INL020202AB3` and `PBK020202AB1` are twelve characters issued with `612`, and
the second stored customer `OTR030303CD4` was inserted raw with it — so they became `INLE020202AB3`,
`PBKE020202AB1` and `OTRE030303CD4`. That was not cosmetic: `CustomerService.createInlineReceiver` is a
fourth write path, so an inline receiver a document states is judged by the same pair rule.

The count in `L3` and `D6` said "three that apply to both"; the table has **two**, `610` and `626`, and both
were re-checked against both sources. The table is what `T1` implements and the prose was corrected, so the
correction is recorded here instead of living only in a conversation.

The clearest illustration of `D2` is a fixture of this module: `FiscalDocumentSeed` writes its issuer with an
eleven-character RFC (`"RFC" + suffix`), so `PersonaFiscal.ofRfc` derives no type and the pair rule is
silent for it. That is the guard's behaviour on a length that states no type, and the reason the rule is
length-only: an eleven-character RFC is a shape defect the authority answers with its own error, not a
regime mismatch this tree should invent.

Gate: `./gradlew spotlessApply` then `./gradlew spotlessCheck spotbugsMain test` → **BUILD SUCCESSFUL in
19m 8s**, 1208 test classes, **5390 tests, 0 failures, 0 errors, 0 skipped**. No migration and no change to
the `CHECK` (`D5`): the database still enforces the vocabulary, and the pair is an API rule.

**L5** — independent verification, one verdict per `S#`: **S1–S5 MET**, gate observed once more
(`1208 suites, 5390 tests, 0 failures, 0 errors, 0 skipped`). It re-derived the applicability from `L3` and
from the enum with its own probe (19/19 rows, 0 mismatches, two `AMBAS`) instead of reading the test that
asserts it, and it confirmed the enum still declares the same nineteen codes as `origin/main`, so the
`CHECK` mirror cannot have drifted.

**Risk item 3 found the one defect this unit would have shipped**, and it was outside the module: the
Angular spec that reads this enum by regex (`life-control-app-angular/src/shared/fiscal/regimen-fiscal.spec.ts`)
required the single-argument constant shape and answered **zero** codes once each constant gained its
`Aplica` value — and `angular-ci.yml` filters on that directory, so nothing there ran on this pull
request. The pattern now accepts the optional applicability and the reader asserts the same thing it
always did; executed against the enum it extracts all nineteen, identical and in order to
`REGIMEN_FISCAL_OPTIONS`. The parity guard that spec already carried (`expect(expected.length).toBeGreaterThan(0)`)
is what turns that class of breakage red instead of green.

Three findings are recorded rather than fixed, because each is outside this unit's rule:

- **Error precedence moved** on a company create whose body is invalid twice: the regime is now resolved
  before the builder, so such a body answers `400 regimenFiscal` where it answered `404` for the currency.
  Both are refusals, no legal request changed its answer, and the guard's position before the write is
  what `S3` requires.
- The `400` descriptions on both profile controllers are the generic `"Validation error"`, so the new
  pair refusal is not enumerated in the generated API. That description was already generic for every
  other validation of these endpoints; changing it is its own edit.
- **`CustomerService.updateCustomer` clears the RFC when the request omits it** (`setRfc` is
  unconditional). The guard judges what that write leaves — no RFC, so no pair to judge — which is why
  this unit does not make it worse, but it is a real defect of a full-replacement field and it deserves
  its own unit.

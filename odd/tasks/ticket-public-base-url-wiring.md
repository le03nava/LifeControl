# ODD feature: ticket-public-base-url-wiring

**Repository**: LifeControl — `docker/` (the deployment of a feature the API and the SPA already ship)
**Branch**: `fix/ticket-public-base-url`, cut from `origin/main @ 264175c7`
**Status**: implemented — issue #1115: `app.ticket.public-base-url` defaulted to blank and no compose file declared `TICKET_PUBLIC_BASE_URL`, so the property was permanently empty in every stack and `GET /api/sales-orders/{id}/claim-qr` answered 404 for every sale, Completed ones carrying a claim token included. What it owes: nothing. The API's environment block hands the key to the process with an empty default, `ticket-wiring.test.sh` pins the whole chain and `env-defaults.test.sh` agrees on the same key, and both answers of the endpoint stay the ones the suites already held (`S3`, `S4`). Nothing is deferred.
**Created**: 2026-12-12 · **Risk**: item 5 (delivery and environment: it adds a key to the shipped compose environment, which is the deploy definition this repository starts a stack from)

## Objective

Let a deployment state the public origin a printed ticket's QR opens, so the two states the endpoint already documents — "prints the claim block" and "prints the ticket without it" — are both reachable by declaration instead of only one of them being reachable at all.

## Problem — measured, not assumed

| Fact | Evidence |
| --- | --- |
| The property is blank unless the variable arrives | `application.properties:280` → `app.ticket.public-base-url=${TICKET_PUBLIC_BASE_URL:}` |
| No compose file declared it | `grep -rn "TICKET" docker/docker-compose*.yml` → zero matches (before this change) |
| The API cannot inherit it from anywhere | its container environment is the explicit `environment:` list at `docker/docker-compose.yml:745-812`; the stack declares no `env_file:` at all |
| Blank is a documented answer, not an error | `TicketProperties.java` javadoc on `publicBaseUrl` and the `SalesOrderController` `@ApiResponse(404)` description |
| The 404 is the presence check itself | `SalesOrderController.java:131` → `if (!ticket.isClaimable() \|\| !ticketProperties.isPresent())` |
| Both answers were already covered, so only the wiring was missing | `SalesOrderIntegrationTest.java:6266` `ClaimQrTests` (200 + SVG payload) and `:6482` `ClaimQrWithoutPublicPageTests` (404 on blank) |
| The page the QR opens exists | `life-control-app-angular/src/app/app.routes.ts:102` → `path: 'factura/:companyId/:claimToken'` |

## Specs

Quoted from issue #1115, verbatim.

**S1** — `docker compose config` shows the variable on the api service for base, dev and prod combinations.

**S2** — A test freezes the wiring the way the other environment keys are pinned, so removing the line fails a suite instead of silently restoring the 404.

**S3** — With the variable set, a Completed sale with a claim token answers 200 and an SVG whose payload is the configured origin plus the public path.

**S4** — With the variable blank, the same sale answers 404.

## Tasks

| ID | Specs | What | Depends on | Route | Commit |
| --- | --- | --- | --- | --- | --- |
| T1 | S1, S4 | The key in the API's compose `environment:` block, with an **empty** default: a defaulted origin would put a host nobody chose inside every QR of a newborn environment, which is the failure `application.properties:278` already argues against | — | inline | `fix(docker)` |
| T2 | S2 | `docker/scripts/tests/ticket-wiring.test.sh`: the compose line, its empty default, the Spring property name that reads it, prod/dev not re-declaring it, the template declaring it blank, the SPA route and `CLAIM_PATH` still agreeing, and the 404 still being the presence check | T1 | inline | `fix(docker)` |
| T3 | S3, S4 | The two answers proven by the suites that already held them (`ClaimQrTests`, `ClaimQrWithoutPublicPageTests`), so the fix is the wiring and nothing else moved | T1 | inline | — |
| T4 | S2 | The `TICKET_PUBLIC_BASE_URL=` line in `docker/.env.template`, applied by the operator (`L3`): the path is protected in this session's harness, and `env-defaults.test.sh:301` fails until it exists | T1 | handoff, applied 2026-12-12 | `fix(docker)` |

## Log

**L1** — the operator's request, verbatim: «puedes revisar los issues de fix y ver con cual podemos continuar».

**L2** — 2026-12-12: the three open `bug` issues were compared (#1111 `@ValidRFC`, #1112 generic receiver domicile, #1115 claim QR) and the operator chose **#1115**, the only one verified end to end and the only one that touches no production Java.

**L3** — 2026-12-12: `docker/.env.template` is blocked for this session's `read` and `bash` (harness safety policy on `.env*` paths). The operator chose to apply that one line themselves; the compose line, the suite, the verification and this record stay here. The suites still ran: the block is on the session's own commands, and the repository's scripts read the template as their own job.

**L4** — 2026-12-12: the empty compose default is a decision, not an oversight. `${TICKET_PUBLIC_BASE_URL:-}` mirrors `FISCAL_SF_ENDPOINT=${FISCAL_SF_ENDPOINT:-}` in the same block: a value with no working default is stated as empty so the deployment that has one says so in its own untracked `docker/.env.<env>`.

**L5** — 2026-12-12, evidence rows, in this order:

| Check | Measurement |
| --- | --- |
| RED before the template line | `ticket-wiring.test.sh` → `FAILED: 12 assertion(s) passed, 1 failed` (section 4); `env-defaults.test.sh` → `FAIL: TICKET_PUBLIC_BASE_URL is interpolated in a compose file but .env.template never declares it`; same tree, `fiscal-wiring.test.sh` → `OK: 97 assertion(s) passed` |
| S1, measured with the real command | `docker compose -f docker-compose.yml config` with `TICKET_PUBLIC_BASE_URL=https://tickets.example.test` → `TICKET_PUBLIC_BASE_URL: https://tickets.example.test`; the same for `-f docker-compose.override.yml` (dev) and `-f docker-compose.prod.yml` (prod) — one occurrence each, zero interpolation errors; with the variable unset the same command prints `TICKET_PUBLIC_BASE_URL: ""` |
| Baseline without this change | the anchor's `env-defaults.test.sh` → 0 failures, 108 template keys (104 bound, 4 allowlisted) |
| GREEN after it | `ticket-wiring.test.sh` → `OK: 14 assertion(s) passed`; `env-defaults.test.sh` → 0 failures, 109 keys (105 bound) — the one added key is `TICKET_PUBLIC_BASE_URL`, and it is bound |
| S3, S4 unchanged | `./gradlew test --tests ...SalesOrderIntegrationTest` → `BUILD SUCCESSFUL`; `ClaimQrTests` `tests="6" failures="0"`, `ClaimQrWithoutPublicPageTests` `tests="1" failures="0"` |
| Records | `.github/scripts/tests/odd-status-headers.test.sh` → 78 passed, 0 failed over 218 records; `odd-citations.test.sh` → 29 passed, 0 failed |
| Every docker suite | `for s in docker/scripts/tests/*.test.sh` → **36 suites, all OK** (exit 0) |
| Not run | `shellcheck` is not installed on this machine; `bash -n ticket-wiring.test.sh` passes and the `Shell & Artifact Integrity` job lints `docker/scripts/**` by glob |

**L6** — 2026-12-12: the header of `env-defaults.test.sh` states the template declares 96 keys, measured when that comment was written; the tree carried 108 before this change and 109 after it, so the number is stale by 12 independently of this unit and was deliberately left alone rather than folded into this diff.

**L7** — 2026-12-12: independent verification (Risk item 5) returned **S1-S4 MET** and found one real defect in the suite, which was fixed rather than argued away. The first shape of `T1`'s §1 judged the line's default alone (`compose_default_of`), and that reads empty for a line that does not exist — so it passed on a tree where the fix is absent, which is the vacuum this repository's own record for `odd/tasks/tax-single-expression-and-citation.md` warns about. Measured by the verifier on a fix-absent tree: `10 passed, 3 failed`, with the default assertion among the ten. §1 now compares the whole line, trimmed, against `- $KEY=\${$KEY:-}`: a missing line fails it, a hard-coded origin fails it, and only the pass-through with an empty default passes. `compose_default_of` became dead code with that change and was removed.

The verifier's own blockers: none. Its three non-blocking advisories are recorded instead of fixed here — (a) `template_declares` matches `^KEY=` only, so an `export KEY=` line would read as undeclared, which the template does not use; (b) `report_missing_env_keys` words an empty compose default as "no default in the compose files this environment loads", which an `.env.<env>` that lacks the key will print — pre-existing wording shared with `FISCAL_SF_ENDPOINT`, and report-only; (c) the record and the suite are untracked until the unit is committed, so nothing above is provable from `HEAD` alone.

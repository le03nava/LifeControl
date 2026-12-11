# Dependabot Gradle pins — spotbugs and both wrappers in one branch

**Status**: implemented — the shared catalog and both wrappers carry the new versions, `FROZEN_PLUGINS`,
`FROZEN_WRAPPERS`, `DEFERRED_WRAPPERS` and the `AGENTS.md` wrapper row moved with them in the same commit, and
the gates are green on this branch.

Four of the nine open Dependabot pull requests (#1061, #1062, #1063, #1064) move two Gradle pins, and none of
them can merge alone: two are the same spotbugs change against the same catalog line, and the wrapper pair is
indivisible because `.github/scripts/tests/gradle-pins.test.sh` asserts both modules print the same
`distributionUrl`. This record is the single reviewed change that replaces all four.

## Specs

- **S1** — One branch carries all four moves: `com.github.spotbugs` `6.5.13` → `6.5.15` in
  `gradle/libs.versions.toml:30`, and `gradle-wrapper` `9.9.2` → `9.9.3` **in both modules**
  (`life-control-api/gradle/wrapper/gradle-wrapper.properties:3` and
  `api-gateway/gradle/wrapper/gradle-wrapper.properties:3`).
- **S2** — Every frozen table moves with its bump, in the same commit: `FROZEN_WRAPPERS` (both labels) and the
  `com.github.spotbugs` row of `FROZEN_PLUGINS`, in `.github/scripts/tests/gradle-pins.test.sh:94-95` and `:104`.
- **S3** — Doc-truth: `AGENTS.md:687` states the wrapper the two modules share, and it names the version this
  change moves.
- **S4** — The gates are green on this tree: every suite in `.github/scripts/tests/`, and
  `./gradlew spotlessCheck spotbugsMain test` in **both** Java modules.
- **S5** — `@types/node` `26` (#1066) and the `typescript-eslint` move (#1088, #1089) are **not** part of this
  change. The first is a design rejection — `toolchain-migration.spec.ts:70-90` ties the major of `@types/node`
  to the major of `engines.node` and `.nvmrc` (`24`) — and the second pair collide with a `typescript-eslint`
  literal pinned at `toolchain-migration.spec.ts:61`. Both are their own units.
- **S6** — `life-control-app-android/gradle/wrapper/gradle-wrapper.properties` still states `9.9.2` and is in no
  frozen table. That gap predates this change and is declared in `odd/tasks/android-ci.md`; widening this diff
  to cover the third wrapper would also mean adding it to the frozen table, which is a different decision.
- **S7** — S6 stops being prose: `gradle-pins.test.sh` enumerates every `gradle-wrapper.properties` on the tree
  and requires each one to be either frozen or a declared deferred exception (`DEFERRED_WRAPPERS`, which names
  the android wrapper). A fourth wrapper, or that one disappearing, fails the suite until someone decides which
  of the two it is. Freezing it is **not** what this does — declaring it is.

## Tasks

| ID | Specs | Task | Route | Commit |
|----|-------|------|-------|--------|
| T1 | S1, S2 | Catalog `spotbugs` `6.5.15` plus the `FROZEN_PLUGINS` row | inline | this branch, slice 1 |
| T2 | S1, S2, S3 | Wrapper `9.9.3` in both modules, `FROZEN_WRAPPERS`, `AGENTS.md` wrapper row | inline | this branch, slice 1 |
| T3 | S4 | Every `.github/scripts/tests/*.test.sh` suite | inline | no commit — evidence in L4 |
| T4 | S4 | `./gradlew spotlessCheck spotbugsMain test` in both modules | inline | no commit — evidence in L5 |
| T5 | S4 | Independent verification (`Risk: item 5`) | `gentle-ai-verify` | no commit — evidence in L7 |
| T6 | S6, S7 | Wrapper enumeration plus `DEFERRED_WRAPPERS` in `gradle-pins.test.sh` | inline | this branch, slice 1 |

## Log

- **L1** — 2026-12-08, the user's original request, verbatim: *"puedes revisar los PR de dependabot, levantar
  sus issues y aprobarlos y ver cual se puede hacer merge"*.
- **L2** — 2026-12-08, the scope decision, verbatim: *"si dale con los 4 cambios en una rama"*. The same turn
  answered the issue question with *"Sin issues: revisar y decir cuáles pueden mergearse"*, which is why no
  issue was created for the four Dependabot pull requests.
- **L3** — 2026-12-08, measured before writing anything, from the CI logs of the four pull requests:
  `gh pr checks` reports `Exactly one type:* label` as `FAILURE` on all four, but the failing step is the
  suite's own self-tests, not the label gate — `gradle-pins: 20 passed, 2 failed` with
  *"catalog declares com.github.spotbugs at version 6.5.15, which the frozen table does not carry"* and
  *"wrapper-api declares distributionUrl … gradle-9.9.3-bin.zip, but the frozen wrapper is … 9.9.2-bin.zip"*
  plus *"the two modules print different distributionUrls"*. The labels were correct all along, which is why
  reading the check name instead of the log sends the fix to the wrong file.
- **L4** — 2026-12-08, S2 covered and the RED reproduced on this tree: before T1/T2 the four pull requests fail
  with exactly the two findings above; after them `gradle-pins.test.sh` reports **21 passed, 0 failed** (it was
  20/2), including *"both modules print the same distributionUrl (…gradle-9.9.3-bin.zip)"*. The full guard run
  is **20 suites, 0 failed**.
- **L5** — 2026-12-08, S4 for the Java half, measured: `./gradlew --no-daemon spotlessCheck spotbugsMain test`
  returns **BUILD SUCCESSFUL** with exit 0 in both modules — `life-control-api` in 19m 1s (it resolves the
  Gradle 9.9.3 distribution and the spotbugs 6.5.15 plugin from the network, which is also the measurement that
  the pins exist) and `api-gateway` in 39s, each reporting `8 actionable tasks: 8 executed` rather than
  `UP-TO-DATE`, so the test task ran.
- **L6** — 2026-12-08, delivery is the user's decision: no push, no pull request and no merge are made by this
  unit. For a human-authored pull request the *"A linked, approved issue"* gate applies — it is skipped only for
  `dependabot[bot]` (`.github/workflows/pr-label-guard.yml:133`, with its rationale in `:125-132`) — so opening
  one needs its own issue with `status:approved`. That line range was first written as `:44-54`, which is where
  the `issue:` job sits relative to the offset of the `sed` that read it and not in the file; the independent
  verification of L7 caught it, and no suite can, because `odd-citations` audits commit hashes and not
  `path:line` ranges. The merge commit is deliberately not written here: `AGENTS.md` derives it with
  `git log -1 --format='%h' -- odd/tasks/dependabot-batch-gradle-pins.md`.
- **L7** — 2026-12-08, independent verification (read-only, `Risk: item 5`), verdict per spec: S1 covered by a
  literal grep of the tree for all four values, with every remaining hit classified — historical records in
  `odd/tasks/` that must not be rewritten, and the android wrapper that S6 declares. S2 covered **and shown
  non-vacuous** by three mutations against a `mktemp -d` copy, never this worktree: the gateway wrapper back at
  `9.9.2` gives *"wrapper-gateway declares distributionUrl …9.9.2-bin.zip, but the frozen wrapper is
  …9.9.3-bin.zip"* plus *"the two modules print different distributionUrls"*; the `FROZEN_PLUGINS` row back at
  `6.5.13` gives *"catalog declares com.github.spotbugs at version 6.5.15, which the frozen table does not
  carry"*; and the catalog back at `6.5.13` gives the mirror finding — so both halves fail alone and the table
  is what enforces them, not the diff. S3 covered. S5 covered with its exclusions re-read from the tree. S6
  **confirmed as declared and measured invisible**: setting the android wrapper to `gradle-0.0.1-bin.zip`
  leaves the suite at 21 passed, 0 failed, because `FROZEN_FILES` names only the two module wrappers — the gap is
  as wide as S6 says, not narrower. On the escape half, the bump moves the Gradle plugin
  (`libs.versions.toml:30` feeding `:61`) and **not** the analyzer (`spotbugs-tool = "4.9.8"`, `:31`, unchanged
  and read by both modules), so the detector set, bug patterns, `effort=MAX`, `reportLevel=MEDIUM` and
  `ignoreFailures=false` are identical and no finding can appear that the baseline does not already exclude; the
  two `exclude.xml` baselines pin no plugin version.
- **L8** — 2026-12-08, S7 covered and shown **non-vacuous** on a `mktemp -d` copy, never this worktree: with the
  suite at **25 passed, 0 failed**, blanking `DEFERRED_WRAPPERS` while the android wrapper stays gives
  *"wrapper life-control-app-android/gradle/wrapper/gradle-wrapper.properties is on the tree but is neither
  frozen in FROZEN_WRAPPERS nor declared deferred"* (24/1, exit 1), and adding a fourth wrapper at the root
  fails twice naming both unaccounted files (24/2, exit 1). The decision this records, stated so it is not
  re-litigated: the android wrapper is **declared**, not frozen — freezing it would pick a Gradle version for a
  build nobody measured. A regex audit of every `path:line` citation in `odd/tasks/` was considered in the same
  pass and **rejected**: it would not have caught L6's defect, which was the right file with the wrong range,
  and a global pattern over 215 hand-written records buys false positives that then need a suppression list —
  the per-surface, fixture-backed shape of `adr-migration-citations.test.sh` is the one that works.

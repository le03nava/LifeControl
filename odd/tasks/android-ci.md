# Android CI

**Status**: implemented — `life-control-app-android/` gained the path-filtered workflow that was
missing (`.github/workflows/android-ci.yml`, job `Build`): it installs the Android SDK platform the
module compiles against, resolves through the module's own wrapper, and runs `assembleDebug` plus
`lintDebug`. The trigger-parity suite now names it, a new offline suite keeps the installed platform,
the module path and that registration from drifting apart, and `CONTRIBUTING.md` §6 and `AGENTS.md`
name the sixth workflow.

## Specs

**S1 — the filter.** `android-ci.yml` filters `push` (under `branches: [main]`) and `pull_request` by
*the same* two paths: `'life-control-app-android/**'` and `'.github/workflows/android-ci.yml'`. A
component workflow whose two triggers disagree is a ruleset that runs on one event and not the other;
`workflow-trigger-parity.test.sh:196-207` asserts equality and non-emptiness per trigger.

**S2 — the registration.** The parity suite names its workflows *literally*
(`workflow-trigger-parity.test.sh:189`) and nothing used to fail when the list was short: a fifth
workflow was accepted with no assertion on its `paths:` blocks and nothing in the output saying so.
Two readers close it. The list gains `android-ci.yml`, and a new section iterates
`.github/workflows/*.yml` and fails any workflow that declares `paths:` under `pull_request` without
being named there — measured, dropping `android-ci.yml` from the list reports `FAIL: android-ci.yml
filters paths but is not named in the list above` (46 passed, 1 failed). The wiring suite reads the
`for workflow in …` line rather than the file, because a comment that names the workflow satisfied a
whole-file grep (measured on the first version of that assertion, and the reason it was replaced).

**S3 — the pin vocabulary.** Top-level `permissions: contents: read`, no inline `permissions:` value,
and every `uses:` anchored to a 40-hex commit with its released tag in a trailing `# vN` comment. Each
of the four is a named failure in `workflow-pins.test.sh:113`, `:129`, `:135` and `:161-167`; a write
scope is rejected outright rather than justified with a comment (`:35-38`).

**S4 — the SDK platform is not a free choice.** `life-control-app-android/app/build.gradle.kts:8-9`
compiles against `compileSdk = 37` with `compileSdkMinor = 2`. Since 37.1 and 37.2 ship as *separate*
packages, the installed package id is `platforms;android-37.2` (`ls ~/Android/Sdk/platforms` on the
machine that built the module: `android-36`, `android-37.0`, `android-37.2`). The workflow installs
that platform and `build-tools;37.0.0`; a runner that installed `android-36` fails with a resolver
error that reads like a code defect, so the pairing is asserted offline instead of discovered there.

**S5 — the toolchain matches the module.** JDK 21, `distribution: temurin`, `cache: gradle` — the same
`actions/setup-java` input block `api-ci.yml:53-57` uses, because `app/build.gradle.kts:24-25,36` sets
`VERSION_21` as source/target compatibility and `jvmToolchain(21)`. AGP is `9.5.3`
(`life-control-app-android/gradle/libs.versions.toml:2`, not the root catalog, which has no AGP entry
at all) with Kotlin built in: `org.jetbrains.kotlin.android` is declared `apply false` and never
applied (`life-control-app-android/build.gradle.kts:3`).

**S6 — what the job runs, and what it does not.** `./gradlew --no-daemon assembleDebug` and
`./gradlew --no-daemon lintDebug`, from `working-directory: life-control-app-android`: the module is
its own build with its own wrapper (root build deleted in #894), so a `./gradlew` at the repository
root is not a thing that exists. **No `test` task**, because the module has no test source set: `app/`
holds `src/main/{kotlin,res}` only, and `testImplementation(libs.junit)` at
`app/build.gradle.kts:52` has nothing under it. A zero-source `test` step is a green line that asserts
nothing, and the record says so instead of shipping one.

**S7 — the documentation half.** `CONTRIBUTING.md:163` says "Five workflows run from
`.github/workflows/`" and its §6 table (`:165-171`) is the contract `contributing-job-names.test.sh`
compares against **in both directions** — a workflow with no §6 row fails, and a §6 name with no job
fails. The sixth row carries the job name `Build` verbatim, the "four component workflows" sentence
becomes five, and the two `AGENTS.md` sentences that count component workflows (`:164`, `:683`) follow.

**S8 — what this unit does not touch.** No Kotlin, Gradle or manifest change: the module keeps
building exactly as it did on the machine where it was measured. `gradle-pins.test.sh:86-95` freezes
*two* wrappers and does not cover this third one — a real gap, and not one this unit closes, because
extending it is a Gradle-version decision, not a CI one.

## Tasks

| Id | Spec | What | Route | Commit |
|----|------|------|-------|--------|
| T1 | S1-S6 | `.github/workflows/android-ci.yml` | inline | - |
| T2 | S2, S4 | register the workflow in `workflow-trigger-parity.test.sh`; add `android-ci-wiring.test.sh` | inline | - |
| T3 | S7 | `CONTRIBUTING.md` §6 and the `AGENTS.md` counts | inline | - |
| T4 | all | run the offline gate (every suite in `.github/scripts/tests/`) | inline | - |
| T5 | S1-S7 | independent verification (Risk item 5) | `gentle-ai-verify` | - |

## Log

- **L1** — «en que nos quedamos de la parted e android»
- **L2** — unit chosen, quoted from the option the human selected: **"CI del módulo Android"** —
  "android-ci.yml path-filtrado: hoy una regresión del módulo no la ve ningún job. Es la unidad que
  #1086 dejó declarada."
- **L3** — evidence that produced S2, S4 and S6, measured on `origin/main` @ `c3ec2899`: the parity
  suite's literal workflow list (`:189`), `app/build.gradle.kts:7-8` (`compileSdk = 37`,
  `compileSdkMinor = 2`) against `ls ~/Android/Sdk/platforms`, and the absence of any test source set
  under `life-control-app-android/app/src/`. `android-actions/setup-android@v4.0.4` resolves to
  `be39fa834029ff78f1a44aa3bb0819b8fc2bd8fd` (`git ls-remote`), the SHA the workflow pins.
- **L4** — there is no precedent for an Android SDK in CI: `grep -ri "sdkmanager\|ANDROID_HOME\|
  setup-android" .github/` finds nothing, so this is the first third-party action added to the
  vocabulary since `pin-enforcement`, and it enters under the same rule (40-hex SHA + tag comment).
- **L5** — the runner half closed itself on the first run. `Android CI / Build` ran on pull request
  #1091 (run `47966302481`) and **succeeded in 2m40s**, which is the observation S4 was missing: the
  `packages` input accepts that space-separated list, the wrapper downloads its own distribution on
  `ubuntu-latest`, and `assembleDebug` plus `lintDebug` pass there. What the run does **not** prove is
  that a compile error in the module fails it — the module compiles today; that half stays inferred
  from the commands, not observed. Still deferred: `gradle-pins.test.sh` freezes two wrappers and not
  this third one (S8).
- **L6** — the offline gate was measured, not assumed: `for s in .github/scripts/tests/*.test.sh; do
  "$s"; done` reports **20 suites, 0 failed, 619 assertions** on this tree, and
  `koalaman/shellcheck:v0.11.0` — the image the guard pins — reports no finding on the new suite.
  `AGENTS.md`'s suite count said 17 suites and 364 assertions; it now carries the measured numbers.
- **L7** — the record first carried the branch commit's SHA in the `## Tasks` table, and
  `odd-citations.test.sh` failed twice on it: a commit that is not an ancestor of `origin/main` is not
  provenance — it resolves as an object and proves nothing — and it also broke the suite's own
  "the tree on the branch passes" fixture. The table now cites no SHA and delivery evidence will be a
  dated log entry naming the merge commit, which is where this repository puts it.
- **L8** — independent verification (`gentle-ai-verify`, Risk item 5) returned PASS on S1-S8 with four
  advisories; three are fixed in this unit. The binding: the registration check was
  comment-satisfiable (it reads the `for workflow in …` line now, and the parity suite gained the
  directory-wide completeness section). The docs: `CONTRIBUTING.md` §7 still said "four component
  checks" and listed four, so it now says five and names `Build` for `android-ci.yml`. The citations:
  four lines in this record pointed one or two lines off (`app/build.gradle.kts:7-8` → `:8-9`,
  `:25-27,37-39` → `:24-25,36`, `:55` → `:52`, and the AGP pin lives in
  `life-control-app-android/gradle/libs.versions.toml`, not the root catalog). The fourth advisory —
  `AGENTS.md`'s `## Development Commands` has no Android section while `CONTRIBUTING.md` sends the
  reader there — is pre-existing and left to the unit that documents the module.
- **L9** — delivery, dated 2026-12-08: pull request **#1091** (`type:chore`, `Closes #1090`), three
  commits, 408 authored lines. Four checks green on the branch head: `Android CI / Build` (2m40s),
  `Shell & Artifact Integrity` (40s), `Exactly one type:* label` and `A linked, approved issue`. The
  merge commit is the evidence a later reader cites; this entry records what was observed, not a
  promise about the merge.

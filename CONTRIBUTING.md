# Contributing to LifeControl

This is the entry point for contributing to this repository. It states the flow and links the file
that owns each rule instead of restating it. The precedence order is
`AGENTS.md` > `CONTRIBUTING.md` > `docs/**` > conventions implied by the code (`project-conventions`
Hard Rule 1), so `AGENTS.md` still wins where the two overlap. Component detail lives in
`life-control-api/AGENTS.md` and `life-control-app-angular/AGENTS.md`.

## 1. Every change starts with an approved issue

Open an issue before writing code. The issue states the problem, the expected outcome and its
**acceptance criteria** — the observable conditions that decide whether the change is done. The
issue forms in `.github/ISSUE_TEMPLATE/` mark those three fields required.

The issue must carry `status:approved` **before the pull request is opened**. Approval is a human
decision recorded on the issue, not a label the author applies to their own request. This is
invariant 4 of `.agents/skills/project-conventions/references/labels.md`.

Link the issue from the pull request body (`.github/PULL_REQUEST_TEMPLATE.md`):

- On the **default branch** (`main`) use a closing keyword: `Closes #123`.
- On a **chained slice** — a pull request whose base is another branch — use `Refs #123`. GitHub
  interprets closing keywords only against the default branch, so a `Closes` on a child slice would
  reference the issue without ever closing it.

**Only the last slice of a chain carries the closing keyword.** Every earlier slice keeps
`Refs #123` and adds a declaration on a line of its own — the line has to start with the marker,
and the colon is part of it — naming the same issue:

```text
Part of a chain: #123
```

The declaration is what keeps the reference legal at the step every chain actually goes through: a
slice is opened against its parent with `Refs`, and **retargeted to the default branch** before it can
merge. There a bare `Refs` is rejected as a missing closing keyword, and the closing keyword would
close an issue the later slices still need open — the failure measured on the nine-slice chain that
landed as #582-#590 (issue #572), where merging the first slice closed the mandate with eight slices
still open and the issue had to be reopened once per remaining slice. With the declaration the slice
is retargeted and merged in order, and the issue stays open until the last slice lands and closes it.

The declaration is narrow on purpose, because it relaxes a merge gate: it is accepted only when the
number it names is one the same body references, only in the documented form and starting a line of
its own (a sentence that happens to contain the phrase declares nothing, and four leading spaces make
it a Markdown code block, which is documentation), only in prose (a quoted or fenced declaration is
documentation, not a declaration), and only on the default branch — off it `Refs` was already legal
and the declaration decides nothing. It relaxes the keyword rule and nothing else: the issue must
still be open and carry `status:approved`, and a body carrying only the declaration still fails,
because naming an issue is not linking it.

`.github/workflows/pr-label-guard.yml` enforces this for every pull request. Its `A linked, approved
issue` job fails when the body has no usable reference, or references a closed issue, a pull request,
another repository, or an issue without `status:approved`. A `Refs #123` on the default branch fails
too unless the body declares the chain with `Part of a chain: #123`, and the message names both ways
out. The rules live in `.github/scripts/check-issue-reference.sh`; the guard's own failure modes are
covered offline by `.github/scripts/tests/check-issue-reference.test.sh`.

## 2. One `type:*` label per pull request

Every pull request carries **exactly one** `type:*` label — never zero, never two — chosen from the
six names `.agents/skills/project-conventions/references/labels.md` declares. `.github/PULL_REQUEST_TEMPLATE.md`
renders the same six names as checkboxes beside the label to apply; ticking the box is not enough,
because the guard reads labels, not the body.

`.github/workflows/pr-label-guard.yml` fails the pull request from its `Exactly one type:* label`
job when the label set is empty, doubled or off-vocabulary. The guard's script is
`.github/scripts/check-pr-type-labels.sh`, and the name-by-name vocabulary it accepts is declared in
`.agents/skills/project-conventions/references/labels.md`.

A pull request that is genuinely two change types is two pull requests.

## 3. Keep the review small: the ~400-line budget and chained slices

This repository reviews against an advisory budget of about **400 authored changed lines** per pull
request. **What the number counts, because a budget nobody can recount is a budget nobody obeys:**
*authored* lines — lock files are excluded, and so are generated fixtures, because neither is written
here and both are read by the tool that consumes them. **Test code is counted** (a suite a change needs
is part of the change) but it is reviewed by its **assertions** rather than line by line, so a unit that
expends most of its budget on suites spends it on the cheapest thing to read and the most valuable to
keep. The budget therefore never rewards leaving a suite out: a change that ships a defect to stay under
400 lines spent the budget wrong.

A slice that cannot fit inside the budget without losing a cohesive unit is split into a
**chain**: each slice branches from the previous slice, and each pull request is read on its own.
**Slices are commits inside one pull request, a chain is for units that are independent of each
other, and the ODD record never gets a pull request of its own** — the record and the code it
describes are one review, which is what keeps a unit to one pull request.
The mechanics — the base-branch deletion failure mode, the pre-merge guard, the order of operations
and the anti-patterns — belong to
`.agents/skills/project-conventions/references/pr-chains.md`, and that file is the source of truth.

The short version for a contributor, whose detail is in that reference:

- Before merging a parent slice, run its pre-merge guard and retarget any open dependents
  (`gh pr edit <n> --base main`); a base branch with open dependents must not be deleted.
- Keep automatic head-branch deletion off while a chain is open — it is a repository setting, not a
  repository fact (see the branch-protection runbook below).
- Record the intended merge order before the first merge, because each child's diff still carries
  its parent's work.

## 4. Work in a worktree

Every unit of work starts in its own worktree — one branch, one worktree, one unit of work, one agent
per worktree — and **that is not a parallelism rule**: it holds when you are the only person and the only
agent working, in sequence, which is the case that produces every anchor incident this repository has
had. The anchor stays on `main` and clean, and it is never an edit target: it is the reference for
`fetch`, `log` and `rebase`, and a change made there either cannot be committed or lands on a branch
that can never be pushed.

```bash
cd ~/workspace/<repo> && git checkout main && git pull
git config core.hooksPath .githooks      # once per clone; linked worktrees share it
./.github/scripts/new-unit.sh <branch>   # branch = the unit; the directory slug is derived from it
```

`core.hooksPath` has **two** values in circulation and **both give the same two guarantees** — the anchor
guard and formatting — so a clone holding either one is not misconfigured. The command above points it at
`.githooks`, the repository hook, which refuses a commit on the default branch and formats the staged
Angular files from the app's own directory whenever `life-control-app-angular/node_modules` exists. Running
`npm install` in the Angular app rewrites it to `life-control-app-angular/.husky/_`, from that package's
`prepare` script; what runs behind that value is `life-control-app-angular/.husky/pre-commit`, which does
not format on its own — it runs `bash ../../.githooks/pre-commit` and exits with its code. Reading a value
other than the one above from `git config --show-origin --get core.hooksPath` is therefore not a finding:
when the guard does not act, look at the hook, not at the value.

Before anything else in a session, three reads in the anchor:

```bash
git fetch origin
git status --short                 # must be empty; if it is not, stop and ask whose it is
git log --oneline origin/main -1   # the base of the unit is origin/main, not the local main
```

A dirty anchor is somebody mid-unit, and nothing discards it. The anchor runs only reads and
fast-forwards — `fetch`, `pull --ff-only`, `log`, `diff`, `status`, `worktree add/remove/prune` — and never
`reset`, `stash`, `clean`, `checkout -b`, `rebase`, an edit or a commit. Refs are shared by every worktree
of the clone, so moving `main` in the anchor also moves the base of any unit in flight.

The worktree directory is `~/workspace/<repo>-worktrees/<slug>`, a sibling of the repository, with
`<slug>` equal to the branch name with `/` replaced by `-`; the script derives it, so the two cannot
disagree. `.githooks/pre-commit` refuses a commit on the default branch and prints the way out, with
`ALLOW_MAIN_COMMIT=1` for a commit you decide is deliberate. The full model — creation, verification,
cleanup order, the Pi trust requirement and the anti-patterns — is in
`.agents/skills/project-conventions/references/worktrees.md`.

## 5. Leave an evidence record

A substantial unit of work leaves a versioned record in `odd/tasks/`, named after its slug. The
record travels in the pull request that carries the work, and its `**Status**:` line is final there:
it states what the work is and what remains — never a live delivery state such as "not pushed" or
"awaiting review", and never a pull-request number or a merge commit that do not exist yet. Delivery
detail belongs in the record's dated evidence log, and naming the delivery identity in the header is
optional rather than required, which is what keeps the unit to **one** pull request. The header shape
and the measured failure mode that produced the rule are in
`.agents/skills/project-conventions/references/feature-records.md`, and `AGENTS.md` summarises the
same convention under `## Registros ODD`.

## 6. Gates CI runs

Six workflows run from `.github/workflows/`. Each job's `name:` is quoted verbatim because the
branch-protection runbook below names required checks by exactly those strings.

| Workflow | Runs on | Job `name:` |
| --- | --- | --- |
| `.github/workflows/pr-label-guard.yml` | every pull request (no `paths:` filter) | `Exactly one type:* label`, `A linked, approved issue` |
| `.github/workflows/api-ci.yml` | `life-control-api/**`, `.github/workflows/api-ci.yml` | `Static analysis`, `Test` |
| `.github/workflows/gateway-ci.yml` | `api-gateway/**`, controllers under `life-control-api/**`, `.github/workflows/gateway-ci.yml` | `Check` |
| `.github/workflows/angular-ci.yml` | `life-control-app-angular/**`, `.github/workflows/angular-ci.yml` | `Lint & Build`, `Unit tests`, `Coverage` |
| `.github/workflows/android-ci.yml` | `life-control-app-android/**`, `.github/workflows/android-ci.yml` | `Build` |
| `.github/workflows/docker-build-integrity.yml` | `docker/**`, the two `Dockerfile`s and `build.gradle`s, `.github/workflows/docker-build-integrity.yml` | `Shell & Artifact Integrity` |

The label guard's self-tests run the offline suites in `.github/scripts/tests/`, and its `ShellCheck`
step lints every shell file that runs in CI or in a clone — `.github/scripts/**`, `.githooks/*` and
`k8s/**`; `docker/scripts/**` is linted by `Shell & Artifact Integrity`. The roots that must be covered
are frozen in `.github/scripts/tests/workflow-pins.test.sh`, so a glob that stops naming one fails a
suite instead of leaving its files unlinted and green. The five component workflows run their component's
lint, build and test gate; `android-ci.yml` runs no test task on purpose, because the Android module
has no test source set yet and an empty one would be a green line asserting nothing. The exact
commands are in `AGENTS.md` under `## Development Commands` and
in the `Dispatch` table of `.agents/skills/project-conventions/references/index.md`. Each component
workflow filters both `push` and `pull_request` by the same `paths:` block, so a merge to `main`
runs a component's gate only when the merged paths match it, and `pr-label-guard.yml` carries no
`push` trigger at all: a merge that touches no listed path runs no component check, and the absence
of a component check in `gh pr checks` is what predicts it.

## 7. Branch protection

**Applying these settings is a repository-admin action.** Branch protection, required status checks
and merge strategies are provider-side settings: this repository can state them, and a maintainer
with admin access to `le03nava/LifeControl` must apply them. Nothing in the repository can enforce
its own protection rules, and a fresh checkout cannot prove the settings are in place — verify them
with the command at the end of this section.

Measured on 2026-10-19, `main` **is protected**, with the settings above applied:

```console
$ gh api repos/le03nava/LifeControl/branches/main/protection \
  --jq '{strict: .required_status_checks.strict, contexts: .required_status_checks.contexts,
         reviews: .required_pull_request_reviews.required_approving_review_count,
         enforce_admins: .enforce_admins.enabled}'
{"contexts":["Exactly one type:* label","A linked, approved issue"],"enforce_admins":true,"reviews":0,"strict":true}
```

The earlier measurement, on 2026-10-17, found it unprotected —
`gh api repos/le03nava/LifeControl/branches/main/protection` answered
`gh: Branch not protected (HTTP 404)` — and the runbook above was applied in between. Protection is
provider state, not a repository fact, so re-measure before relying on either reading.

Two consequences cost a delivery attempt each to discover, and both follow from that output:

- **`strict: true` requires the head branch to be up to date with `main`.** A pull request whose branch
  is behind is refused with `the head branch is not up to date with the base branch`, and the remedy is
  to bring `main` into the branch with a **merge**, never a rebase: a rebase rewrites the commit ids an
  ODD record cites (`references/feature-records.md`), leaving the record citing commits that no longer
  exist. Budget for the check re-run that updating the branch triggers.
- **`enforce_admins: true` leaves no bypass.** `gh pr merge --admin` cannot merge past the required
  checks and contexts; the only path is to satisfy them. Since the required contexts are the two
  `pr-label-guard.yml` jobs, a pull request missing the linked, approved issue or the single `type:*`
  label cannot be merged at all, by anyone.

### Settings to apply to `main`

| Setting | Value | Why |
| --- | --- | --- |
| Require a pull request before merging | on | No direct push to `main`: every change is read as a pull request. |
| Required approving reviews | 1 | One approval is the review floor. `.github/CODEOWNERS` routes it to the owner of the touched area. |
| Dismiss stale pull request approvals when new commits are pushed | on | An approval applies to the diff it saw; a later push invalidates it. |
| Require conversation resolution before merging | on | An unresolved review thread is a pending decision, not a note. |
| Require branches to be up to date before merging (strict) | on | The checks run against the merge result, not against a stale base. |
| Required status checks | `Exactly one type:* label`, `A linked, approved issue` | The two jobs of `.github/workflows/pr-label-guard.yml` — the only workflow here with no `paths:` filter, so they report on every pull request. |
| Allow merge commits | on | The two-parent merge commit is the delivery evidence this repository records (`.agents/skills/project-conventions/references/feature-records.md`). |
| Allow squash merging | off | A squash rewrites the history a record cites. |
| Allow rebasing | off | A rebase does the same. |
| Automatically delete head branches (`delete_branch_on_merge`) | off while any chain is open | Deleting the base branch of an open pull request closes it with no retarget (`.agents/skills/project-conventions/references/pr-chains.md`). |

**Why the five component checks are not required.** `.github/workflows/api-ci.yml` (`Static analysis`,
`Test`), `.github/workflows/gateway-ci.yml` (`Check`),
`.github/workflows/angular-ci.yml` (`Lint & Build`, `Unit tests`, `Coverage`),
`.github/workflows/android-ci.yml` (`Build`) and
`.github/workflows/docker-build-integrity.yml` (`Shell & Artifact Integrity`) filter by
`paths:` under `pull_request`, so each check context reports only when a matching path changed. A
required check that never reports stays *Pending* and blocks the pull request, so requiring a
path-filtered job would block every pull request that does not touch its component — a
markdown-only change would never merge. They still run when their paths match and on `push` to
`main`. After the split, no two component workflows report a job with the same `name:` — `Static
analysis` and `Test` for `api-ci.yml`, `Check` for `gateway-ci.yml`, `Lint & Build`, `Unit tests`
and `Coverage` for `angular-ci.yml`, `Build` for `android-ci.yml`, `Shell & Artifact Integrity` for
`docker-build-integrity.yml`
— and none of them is in the required set as long as the path filters stand.

**A workflow change is not retroactive.** A check runs the workflow file from the tree of *that*
run, so a pull request opened before a workflow changed keeps running the old one until its branch
is updated. Measured on pull request #392 (2026-10-17): after the Dependabot exemption was fixed in
`main`, toggling one label still failed the issue job, because the run's `head_sha` carried the
pre-fix `if:` line and the pull request's merge ref was older than the fix. `strict` already
requires an up-to-date branch, so the remedy is the same one that unblocks the merge: update the
branch (`@dependabot rebase` for a machine-opened pull request), then read `gh pr checks` again
instead of trusting a verdict produced before the change.

### Apply it in the GitHub UI

- **Branch protection**: repository **Settings** → **Branches** → **Branch protection rules** → **Add
  branch protection rule** (or edit the rule whose branch name pattern is `main`) → tick the rows in
  the table above → **Save changes**. Under **Require status checks to pass**, type each of
  `Exactly one type:* label` and `A linked, approved issue` and pick it from the list; a check
  appears there only after it has run at least once.
- **Merge strategies and branch deletion**: repository **Settings** → **General** → **Pull Requests**
  → clear **Allow squash merging** and **Allow rebase merging**, keep **Allow merge commits** ticked,
  and leave **Automatically delete head branches** unticked while a chain is open.

### Apply it with `gh`

`gh` 2.101.0. The two blocks touch different settings: branch protection first, then the
repository-level merge and branch-deletion settings.

```bash
# 1. Protect `main`: pull request required, one approving review, stale approvals dismissed,
#    conversations resolved, branches required to be up to date, and the two always-reporting
#    gate checks required.
gh api --method PUT repos/le03nava/LifeControl/branches/main/protection \
  -H "Accept: application/vnd.github+json" \
  --input - <<'JSON'
{
  "required_status_checks": {
    "strict": true,
    "contexts": [
      "Exactly one type:* label",
      "A linked, approved issue"
    ]
  },
  "required_pull_request_reviews": {
    "dismiss_stale_reviews": true,
    "required_approving_review_count": 1
  },
  "required_conversation_resolution": true,
  "restrictions": null
}
JSON

# 2. Repository settings: keep merge commits, disable squash and rebase, and keep automatic
#    head-branch deletion off while a chain is open.
gh repo edit le03nava/LifeControl \
  --enable-merge-commit=true \
  --enable-squash-merge=false \
  --enable-rebase-merge=false \
  --delete-branch-on-merge=false
```

### Verify it was applied

Read the settings back rather than trusting the write:

```bash
# The protection object; a 404 means `main` is not protected.
gh api repos/le03nava/LifeControl/branches/main/protection

# The three rows that decide a merge, in one shot.
gh api repos/le03nava/LifeControl/branches/main/protection \
  --jq '{strict: .required_status_checks.strict, checks: .required_status_checks.contexts, approvals: .required_pull_request_reviews.required_approving_review_count, dismiss_stale: .required_pull_request_reviews.dismiss_stale_reviews, conversation_resolution: .required_conversation_resolution}'

# The repository-level merge strategies and branch deletion.
gh api repos/le03nava/LifeControl \
  --jq '{merge: .allow_merge_commit, squash: .allow_squash_merge, rebase: .allow_rebase_merge, delete_branch_on_merge: .delete_branch_on_merge}'
```

## 8. Commits

Follow conventional-commit style, `<type>[scope]: <description>`, with the types listed in
`AGENTS.md` under `## Commit & Pull Request Guidelines`. Keep tests and documentation in the same
work unit as the code they describe, and leave `Co-Authored-By` trailers out.

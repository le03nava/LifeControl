#!/bin/bash
# ============================================
# LifeControl - Android CI wiring
# ============================================
# Answers four questions about `.github/workflows/android-ci.yml`, the workflow that covers
# `life-control-app-android/`:
#
#   1. does the workflow install the Android SDK platform the module actually compiles against?
#   2. does it install anything at all — or did the substitution below silently match nothing?
#   3. does its `paths:` filter name the module it exists for, and does the build run there?
#   4. is the workflow named in `workflow-trigger-parity.test.sh`, so the parity rule reaches it?
#   5. does it run the module's JVM unit tests, or do they only ever run on a laptop?
#
# (3) is not the same question the parity suite asks. Parity compares the two triggers against each
# other and requires both lists to be non-empty, so a workflow that filtered only
# `.github/workflows/android-ci.yml` on both triggers is perfectly "in parity" and would never run for
# a change to the module. The module path is therefore asserted here, by membership.
#
# (4) exists because the parity suite enumerates its workflows literally
# (`workflow-trigger-parity.test.sh:189`) and nothing fails when the list is short: a workflow missing
# from it is accepted with no `paths:` filter at all, in silence. `workflow-pins.test.sh` and
# `contributing-job-names.test.sh` iterate a glob and so cover a new file by existing; that one list
# does not, and this assertion is what closes the hole.
#
# (1) has a real failure mode of its own. `app/build.gradle.kts` declares `compileSdk = 37` with
# `compileSdkMinor = 2`, and because 37.1/37.2 are separate SDK packages the installed id is
# `platforms;android-37.2`, not `platforms;android-37`. The platform id is *derived* from the module
# rather than hardcoded here, so bumping one without the other fails this suite instead of failing on a
# runner with an error that reads like a Kotlin problem.
#
# (2) is the guard on that derivation: substituting a different platform id into a scratch copy must
# make the check report a mismatch. Without it a check that returned "match" for everything, or a
# substitution that matched nothing, would look exactly like a green run.
#
# Every assertion reads the workflow with its comments stripped first. A `platforms;android-37.2`
# that only appears in an explanatory comment is not an install, and reading the raw file would let a
# comment satisfy the check while the step installed nothing — the very drift this suite exists for.
#
# No network, no `gh`, no YAML library, no git: the artifact is one small file and the comparison is
# exact. Point it at another checkout or a scratch copy by passing a root directory as the first
# argument (or with REPO_ROOT).
#
# Run: ./.github/scripts/tests/android-ci-wiring.test.sh
# Exits 0 only when every case passes.

set -u

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="${1:-${REPO_ROOT:-$SCRIPT_DIR/../../..}}"

WORKFLOW="$REPO_ROOT/.github/workflows/android-ci.yml"
GRADLE="$REPO_ROOT/life-control-app-android/app/build.gradle.kts"
PARITY="$REPO_ROOT/.github/scripts/tests/workflow-trigger-parity.test.sh"
MODULE_PATH="life-control-app-android/**"

TMP="$(mktemp -d)" || {
	printf 'FAIL: cannot create a scratch directory (TMPDIR=%s)\n' "${TMPDIR:-unset}" >&2
	exit 1
}
[ -d "$TMP" ] || {
	printf 'FAIL: the scratch directory is not usable: %s\n' "$TMP" >&2
	exit 1
}
trap 'rm -rf "$TMP"' EXIT

PASS_COUNT=0
FAIL_COUNT=0

pass() {
	printf 'PASS: %s\n' "$1"
	PASS_COUNT=$((PASS_COUNT + 1))
}

fail() {
	printf 'FAIL: %s\n' "$1"
	FAIL_COUNT=$((FAIL_COUNT + 1))
}

# platform_id <gradle-file>
# Prints `platforms;android-<sdk>.<minor>` from the module's `compileSdk` and `compileSdkMinor`
# declarations, or nothing when either half is absent. Nothing is deliberately *not* a wildcard: the
# caller treats an empty result as a failure, because a check that greps for the empty string matches
# every file.
platform_id() {
	local sdk minor
	sdk="$(sed -n 's/^[[:space:]]*compileSdk[[:space:]]*=[[:space:]]*\([0-9][0-9]*\)[[:space:]]*$/\1/p' "$1" | head -1)"
	minor="$(sed -n 's/^[[:space:]]*compileSdkMinor[[:space:]]*=[[:space:]]*\([0-9][0-9]*\)[[:space:]]*$/\1/p' "$1" | head -1)"
	if [ -z "$sdk" ] || [ -z "$minor" ]; then
		return 0
	fi
	printf 'platforms;android-%s.%s' "$sdk" "$minor"
}

# installs_platform <comment-free-workflow> <package-id>
# True when the workflow asks for that exact SDK package. An empty id is never installed, so an
# unreadable module can never produce a match.
installs_platform() {
	if [ -z "$2" ]; then
		return 1
	fi
	grep -Fq -- "$2" "$1"
}

echo "== the artifacts this suite reads =="
for file in "$WORKFLOW" "$GRADLE" "$PARITY"; do
	if [ -r "$file" ]; then
		pass "${file#"$REPO_ROOT"/} is readable"
	else
		fail "${file#"$REPO_ROOT"/} is readable"
	fi
done

# The workflow as code, with every explanatory comment removed. A prose mention of a package or a
# path satisfies nothing below.
STRIPPED="$TMP/workflow.yml"
sed 's/#.*$//' "$WORKFLOW" >"$STRIPPED"
if [ -s "$STRIPPED" ]; then
	pass "the workflow keeps instructions once its comments are dropped"
else
	fail "the workflow keeps nothing but comments"
fi

echo "== the workflow installs the platform the module compiles against =="
EXPECTED_PLATFORM="$(platform_id "$GRADLE")"
if [ -n "$EXPECTED_PLATFORM" ]; then
	pass "app/build.gradle.kts declares $EXPECTED_PLATFORM"
else
	fail "app/build.gradle.kts declares no compileSdk/compileSdkMinor pair this suite can read"
fi
if installs_platform "$STRIPPED" "$EXPECTED_PLATFORM"; then
	pass "the workflow installs $EXPECTED_PLATFORM"
else
	fail "the workflow does not install $EXPECTED_PLATFORM"
fi

echo "== the platform check can report a mismatch =="
STALE="$TMP/stale-platform.yml"
sed 's/platforms;android-[0-9][0-9]*\.[0-9][0-9]*/platforms;android-1.1/' "$STRIPPED" >"$STALE"
if cmp -s "$STRIPPED" "$STALE"; then
	fail "the stale-platform probe changed nothing, so it proves nothing"
else
	pass "the stale-platform probe changed the installed platform"
fi
if installs_platform "$STALE" "$EXPECTED_PLATFORM"; then
	fail "the platform check accepts a workflow that installs a different platform"
else
	pass "the platform check rejects a workflow that installs a different platform"
fi

echo "== the workflow filters and builds the module it exists for =="
if grep -Fq -- "'$MODULE_PATH'" "$STRIPPED"; then
	pass "the paths filter names $MODULE_PATH"
else
	fail "the paths filter does not name $MODULE_PATH"
fi
if grep -Fq -- 'working-directory: life-control-app-android' "$STRIPPED"; then
	pass "the build runs in life-control-app-android"
else
	fail "the build does not run in life-control-app-android"
fi

echo "== the workflow runs the module's unit tests =="
# (5) closes the gap a test-only branch has by default: `testImplementation(junit)` in the module and a
# test source set are exactly what a workflow that only assembles and lints never executes. The rule the
# module's tests assert is not visible from `assembleDebug` — it compiles either way.
runs_unit_tests() {
	grep -Fq -- 'testDebugUnitTest' "$1"
}
if runs_unit_tests "$STRIPPED"; then
	pass "the workflow runs the module's unit tests"
else
	fail "the workflow never runs the module's unit tests, so a red test merges green"
fi

NOTESTS="$TMP/no-tests.yml"
sed 's/testDebugUnitTest/assembleDebug/' "$STRIPPED" >"$NOTESTS"
if cmp -s "$STRIPPED" "$NOTESTS"; then
	fail "the no-test probe changed nothing, so it proves nothing"
else
	pass "the no-test probe removed the unit-test step"
fi
if runs_unit_tests "$NOTESTS"; then
	fail "the unit-test check accepts a workflow that runs no tests"
else
	pass "the unit-test check rejects a workflow that runs no tests"
fi

echo "== the trigger-parity suite reaches this workflow =="
# The `for workflow in ...` line, not the file. A whole-file grep is satisfied by a comment that
# names the workflow, and the failure this assertion exists for is precisely a missing list entry:
# measured, restoring the four-item list while adding a comment `# android-ci.yml is registered later.`
# left the whole-file version green with the workflow unchecked.
PARITY_LIST=" $(sed -n 's/^for workflow in \(.*\); do$/\1/p' "$PARITY") "
case "$PARITY_LIST" in
*" android-ci.yml "*)
	pass "workflow-trigger-parity.test.sh lists android-ci.yml"
	;;
*)
	fail "workflow-trigger-parity.test.sh does not list android-ci.yml, so no suite checks its triggers"
	;;
esac

printf '\n%d passed, %d failed\n' "$PASS_COUNT" "$FAIL_COUNT"
[ "$FAIL_COUNT" -eq 0 ]

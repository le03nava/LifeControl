#!/bin/bash
# ============================================
# LifeControl - Dockerfile hardening tests
# ============================================
# Three properties of the two Java images, all of them invisible to any other suite:
#
#   1. Java is PID 1. `api-gateway/Dockerfile` shipped `ENTRYPOINT ["sh","-c","java $JAVA_OPTS …"]`
#      with no `exec`, so the shell stayed PID 1, did not forward SIGTERM, and every deploy waited
#      out the stop timeout before SIGKILL. The API module already did it with `exec java …`.
#   2. The build context. Neither module had a `.dockerignore`, so the whole `build/` tree was
#      uploaded on every build.
#
# The second property has a trap this suite exists to keep: the Dockerfile gets its JAR from
# `${JAR_FILE}`, which lives *inside* `build/` (`build/libs/<module>-<version>.jar`). A
# `.dockerignore` that excludes `build/` without re-including that one directory makes `COPY` fail
# and the image unbuildable, so the test asserts the exception pattern instead of the directory
# name. "The build context no longer contains `build/`" is not satisfiable while the JAR lives
# there; shrinking the context to the JAR is.
#
#   3. The heap is a fraction of the container limit. `-Xmx` equal to the limit is the one pairing
#      that leaves no room for what the JVM needs beside the heap, and the cgroup kills the process
#      while the heap is still under its own ceiling. Both images carried that pairing; the API was
#      fixed first, and this suite now holds the shape in both so it cannot come back in either.
#
# No Docker daemon, no network, no Gradle: static checks over the two Dockerfiles, their
# `.dockerignore` files and the env keys that bound the two services.
#
# Run: ./docker/scripts/tests/dockerfile-hardening.test.sh
# Exits 0 only when every check passes.

# No `set -e`: the cases assert return codes, so each is captured explicitly.
set -u

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../_common.sh
source "$SCRIPT_DIR/../_common.sh"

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

# check_equal <description> <expected> <actual>
check_equal() {
	if [ "$2" = "$3" ]; then
		pass "$1 ($3)"
	else
		fail "$1 (expected $2, got $3)"
	fi
}

# assert_contains <name> <needle> <haystack>
assert_contains() {
	if printf '%s' "$3" | grep -qF -- "$2"; then
		pass "$1"
	else
		fail "$1 (missing output: $2)"
		printf '%s\n' "$3" | sed 's/^/        /'
	fi
}

# The two modules that build a Java image from a pre-built JAR.
JAVA_MODULES=(
	api-gateway
	life-control-api
)

# ------------------------------------------
# Java is PID 1: the entrypoint execs it
# ------------------------------------------
for module in "${JAVA_MODULES[@]}"; do
	dockerfile="$REPO_ROOT/$module/Dockerfile"
	entrypoint_line="$(grep -m1 '^ENTRYPOINT' "$dockerfile" || true)"

	assert_contains "$module: the entrypoint execs Java so it is PID 1" "exec java" "$entrypoint_line"
	check_equal "$module: the entrypoint leaves a shell in front of Java" "0" \
		"$(printf '%s' "$entrypoint_line" | grep -c '\["sh", "-c", "java' || true)"
done

# ------------------------------------------
# No Dockerfile hides a failed package install
# ------------------------------------------
# `RUN apk add --no-cache curl || true` is how the gateway shipped a dependency nobody used: the
# same file's HEALTHCHECK probes with `wget`. A failed install is a build that should fail.
for module in "${JAVA_MODULES[@]}"; do
	dockerfile="$REPO_ROOT/$module/Dockerfile"
	hidden="$(grep -cE '^[[:space:]]*RUN[[:space:]].*(apk|apt-get|yum|dnf)[[:space:]].*\|\|[[:space:]]*true' "$dockerfile" || true)"
	check_equal "$module: no package install is hidden behind || true" "0" "$hidden"
done

# ------------------------------------------
# The build context is shrunk, not broken
# ------------------------------------------
for module in "${JAVA_MODULES[@]}"; do
	ignore_file="$REPO_ROOT/$module/.dockerignore"

	if [ ! -f "$ignore_file" ]; then
		fail "$module: ships a .dockerignore"
		continue
	fi
	pass "$module: ships a .dockerignore"

	ignore_body="$(cat "$ignore_file")"

	# The local Gradle cache and the intermediate output are the bulk of the context.
	assert_contains "$module: the ignore file excludes the Gradle cache" "/.gradle/" "$ignore_body"
	assert_contains "$module: the ignore file excludes the build tree" "/build/*" "$ignore_body"

	# The trap: the Dockerfile gets its JAR from `build/libs/`. Excluding the tree without
	# re-including that JAR makes `COPY ${JAR_FILE}` fail at build time.
	assert_contains "$module: the ignore file re-includes the JAR directory" "!/build/libs/" "$ignore_body"
	assert_contains "$module: the ignore file re-includes the JAR" "!/build/libs/*.jar" "$ignore_body"

	# A bare `build/` line excludes the JAR along with the tree.
	check_equal "$module: the ignore file never excludes the JAR's own tree outright" "0" \
		"$(printf '%s\n' "$ignore_body" | grep -cE '^/?build/?$' || true)"

	# And the JAR the Dockerfile copies has to be the one the ignore file keeps.
	jar_file="$(grep -m1 '^ARG JAR_FILE=' "$dockerfile" | cut -d= -f2- || true)"
	assert_contains "$module: the copied JAR lives under the re-included directory" "build/libs/" "$jar_file"
done

# ------------------------------------------
# The heap leaves room for the rest of the JVM
# ------------------------------------------
# A heap cap equal to the container cap is the one combination that leaves no margin: the JVM honours
# `-Xmx` and still needs metaspace, code cache, thread stacks and direct buffers beside the heap, so the
# cgroup OOM killer takes the process while the heap is still under its own ceiling and nothing lands in
# the log. Measured on the API on 2026-11-30: `-Xms256m -Xmx512m` inside a 512m limit, killed by its own
# cgroup (`constraint=CONSTRAINT_MEMCG`, `anon-rss:518056kB`) every 20 s while building the Spring
# context, 394 restarts, the port never opened.
#
# A percentage cannot drift from the limit the way two literals can, and the limit that counts is the one
# the stack actually ships: `setup-env.sh` copies `.env.template` into every `.env.<env>`, so a value
# there shadows the compose default. Checking the percentage alone would pass at 60% of 256m.
#
# Both Java images are checked, because the same pair was loaded in both: fixing only the API moved the
# defect into the other image instead of closing it, and a suite that names one module cannot notice
# the other regressing back.
HEAP_OFF_LIMIT_MIB=256

# to_mib <size> - `1g`/`1024m` to MiB, 0 when the size cannot be read.
to_mib() {
	case "$1" in
	*g | *G) echo $((${1%[gG]} * 1024)) ;;
	*m | *M) echo "${1%[mM]}" ;;
	*) echo 0 ;;
	esac
}

# heap_limit_var <module> - the env key that carries the container limit bounding this image. A module
# without one is a hole in this suite, not a pass.
heap_limit_var() {
	case "$1" in
	life-control-api) echo 'LIFECONTROL_API_MEMORY_LIMIT' ;;
	api-gateway) echo 'API_GATEWAY_MEMORY_LIMIT' ;;
	*) echo '' ;;
	esac
}

for module in "${JAVA_MODULES[@]}"; do
	heap_dockerfile="$REPO_ROOT/$module/Dockerfile"
	limit_var="$(heap_limit_var "$module")"

	if [ -z "$limit_var" ]; then
		fail "$module: the suite names the env key that bounds this image"
		continue
	fi

	check_equal "$module: declares ENV JAVA_OPTS exactly once" "1" \
		"$(grep -c '^ENV JAVA_OPTS=' "$heap_dockerfile" || true)"

	# Docker keeps the last ENV, so a stale earlier line must not be able to win.
	java_opts="$(grep '^ENV JAVA_OPTS=' "$heap_dockerfile" | tail -1 || true)"
	ram_pct="$(printf '%s' "$java_opts" | grep -oE 'MaxRAMPercentage=[0-9]+' | cut -d= -f2 || true)"

	check_equal "$module: the heap is sized as a fraction of the container limit" "1" \
		"$(printf '%s' "$java_opts" | grep -c 'MaxRAMPercentage=' || true)"
	check_equal "$module: no absolute -Xmx competes with that fraction" "0" \
		"$(printf '%s' "$java_opts" | grep -c -- '-Xmx' || true)"

	# The limit the stack ships: the template wins over the compose default, because that is the value
	# every materialized env file carries.
	shipped_limit="$(sed -n "s/^${limit_var}=//p" "$REPO_ROOT/docker/.env.template" | tail -1 || true)"
	if [ -z "$shipped_limit" ]; then
		shipped_limit="$(sed -n "s/.*\${${limit_var}:-\([^}]*\)}.*/\1/p" "$REPO_ROOT/docker/docker-compose.yml" | head -1 || true)"
	fi
	limit_mib="$(to_mib "$shipped_limit")"
	heap_mib=$((limit_mib * ${ram_pct:-0} / 100))
	off_heap_mib=$((limit_mib - heap_mib))

	if [ -z "$ram_pct" ]; then
		# An unreadable percentage is not a margin: it is the absence of one, and computing the split from
		# it turned `512m limit, no fraction` into `512MiB outside a 0MiB heap`, which reads as a pass.
		fail "$module: the headroom outside the heap is computable (no MaxRAMPercentage in JAVA_OPTS)"
	elif [ "$limit_mib" -gt 0 ] && [ "$off_heap_mib" -ge "$HEAP_OFF_LIMIT_MIB" ]; then
		pass "$module: a $shipped_limit limit leaves ${off_heap_mib}MiB outside the ${heap_mib}MiB heap"
	else
		fail "$module: a ${shipped_limit:-unset} limit leaves only ${off_heap_mib}MiB outside the ${heap_mib}MiB heap (needs >=${HEAP_OFF_LIMIT_MIB}MiB)"
	fi
done

# ------------------------------------------
# Summary
# ------------------------------------------
echo "------------------------------------------"
printf 'dockerfile-hardening: %s passed, %s failed\n' "$PASS_COUNT" "$FAIL_COUNT"
if [ "$FAIL_COUNT" -ne 0 ]; then
	exit 1
fi
exit 0

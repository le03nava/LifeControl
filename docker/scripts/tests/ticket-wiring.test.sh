#!/bin/bash
# ============================================
# LifeControl - printed ticket wiring (issue #1115, odd/tasks/ticket-public-base-url-wiring.md)
# ============================================
# The process environment of `lifecontrol-api` is the explicit `environment:` list in
# `docker-compose.yml` -- there is no `env_file:` anywhere in the stack -- so a key that no line
# names cannot reach the JVM whatever the operator writes in `docker/.env.<env>`.
#
# `app.ticket.public-base-url` defaulted to blank and no compose line named `TICKET_PUBLIC_BASE_URL`,
# so the property was permanently empty in every stack and `GET /api/sales-orders/{id}/claim-qr`
# answered 404 for every sale, including Completed ones carrying a claim token. The 404 is a
# documented deployment choice (a blank public base URL prints the ticket without the claim block),
# but a deployment that cannot set the variable cannot make the choice: "configured blank" and
# "impossible to configure" printed the same 404, and the feature was unreachable.
#
# What this suite pins, all of it offline (no Docker daemon, no network, no Gradle):
#
#   1. the API's environment block declares the key -- deleting the line restores the 404 in
#      silence, which is exactly the defect this issue reports;
#   2. the compose default is empty, so no brand-new environment is born carrying a host in every
#      QR that nobody chose -- the same argument the property's own comment makes;
#   3. Spring binds the same variable the compose line passes, so the two names cannot drift;
#   4. the base file is the only one that declares it: prod and the dev override inherit that
#      environment block, and a second declaration would be a second source of truth free to drift;
#   5. the template a new environment is born from declares the key, blank -- the choice, not a value;
#   6. the page a QR points at still exists and still matches the path Java states once, so renaming
#      the route cannot turn every printed QR into a link that opens nothing;
#   7. blank still means 404 and not an error: the endpoint's refusal is the presence check itself.
#
# Run: ./docker/scripts/tests/ticket-wiring.test.sh
# Exits 0 only when every check passes.
set -u

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DOCKER_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
REPO_ROOT="$(cd "$DOCKER_DIR/.." && pwd)"

COMPOSE_BASE="$DOCKER_DIR/docker-compose.yml"
COMPOSE_OVERRIDE="$DOCKER_DIR/docker-compose.override.yml"
COMPOSE_PROD="$DOCKER_DIR/docker-compose.prod.yml"
ENV_TEMPLATE="$DOCKER_DIR/.env.template"
APP_PROPERTIES="$REPO_ROOT/life-control-api/src/main/resources/application.properties"
TICKET_PROPERTIES="$REPO_ROOT/life-control-api/src/main/java/com/lifecontrol/api/salesorder/config/TicketProperties.java"
SALES_ORDER_CONTROLLER="$REPO_ROOT/life-control-api/src/main/java/com/lifecontrol/api/salesorder/controller/SalesOrderController.java"
APP_ROUTES="$REPO_ROOT/life-control-app-angular/src/app/app.routes.ts"

KEY="TICKET_PUBLIC_BASE_URL"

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

check_equal() {
	if [ "$2" = "$3" ]; then
		pass "$1"
	else
		fail "$1 (expected '$2', got '$3')"
	fi
}

assert_absent() {
	if [ ! -f "$2" ]; then
		fail "$1 (missing file ${2#"$REPO_ROOT"/})"
		return 0
	fi
	case "$(cat "$2")" in
	*"$3"*) fail "$1 (unexpectedly found '$3')" ;;
	*) pass "$1" ;;
	esac
}

assert_file_contains() {
	if [ ! -f "$2" ]; then
		fail "$1 (missing file ${2#"$REPO_ROOT"/})"
		return 0
	fi
	case "$(cat "$2")" in
	*"$3"*) pass "$1" ;;
	*) fail "$1 (missing '$3' in ${2#"$REPO_ROOT"/})" ;;
	esac
}

# The line the API service's environment block declares for a key, or nothing when it declares none.
compose_env_line() {
	grep -E "^[[:space:]]*- $2=" "$1" | head -1
}

# Whether the tracked template declares a key at all -- distinct from declaring it with an empty
# value, which is the shape this suite requires and `sed` alone cannot tell apart.
template_declares() {
	grep -qE "^$1=" "$ENV_TEMPLATE" 2>/dev/null
}

# The value the template declares for a key, last occurrence, or nothing when it declares none.
template_value_of() {
	sed -n "s/^$1=//p" "$ENV_TEMPLATE" 2>/dev/null | tail -1
}

# ------------------------------------------
# 1. The API's environment block is what carries the key into the process.
# ------------------------------------------
echo "== 1. the api service is handed the public base URL"

LINE="$(compose_env_line "$COMPOSE_BASE" "$KEY")"

if [ -n "$LINE" ]; then
	pass "the API's environment block declares $KEY, so the value can reach the process"
else
	fail "the API's environment block does not declare $KEY: this service's environment is an explicit list, not an env_file, so every stack answers 404 on the claim QR whatever its docker/.env.<env> says"
fi

# The shape of the line, whole: the variable has to be passed through with an EMPTY default. Judging the
# default alone was vacuous -- `compose_default_of` returns empty for a line that does not exist, so it
# passed on the very tree this suite exists to reject (measured: a fix-absent tree passed it). Comparing
# the line itself makes both halves one discriminator: a missing line fails it, and a defaulted origin
# fails it too.
LINE_SHAPE="$(printf '%s' "$LINE" | sed 's/^[[:space:]]*//')"
check_equal "its line passes the variable through with an empty default -- a hard-coded origin would put a host nobody chose inside every QR of a newborn environment" \
	"- $KEY=\${$KEY:-}" "$LINE_SHAPE"

# ------------------------------------------
# 2. Spring binds the same variable the compose line passes.
# ------------------------------------------
echo "== 2. compose and Spring agree on one variable name"

assert_file_contains "the property that reads the key is still the shipped blank default" \
	"$APP_PROPERTIES" "app.ticket.public-base-url=\${$KEY:}"
assert_file_contains "and it is bound to the record that normalizes it" \
	"$TICKET_PROPERTIES" 'prefix = "app.ticket"'
assert_file_contains "whose field is the URL the QR encodes" \
	"$TICKET_PROPERTIES" "record TicketProperties(String publicBaseUrl)"

# ------------------------------------------
# 3. One declaration, inherited everywhere it is not repeated.
# ------------------------------------------
echo "== 3. the base file is the only declaration, so the environments cannot drift"

DECLARATIONS="$(grep -cE "^[[:space:]]*- $KEY=" "$COMPOSE_BASE")"
check_equal "the base compose declares the key exactly once" "1" "$DECLARATIONS"

assert_absent "prod does not re-declare it (it inherits the base environment block)" \
	"$COMPOSE_PROD" "$KEY="
assert_absent "the dev override does not re-declare it either" \
	"$COMPOSE_OVERRIDE" "$KEY="

# ------------------------------------------
# 4. A brand-new environment is born blank, which is a stated 404 and not a guess.
# ------------------------------------------
echo "== 4. the template a new environment is born from declares the key, blank"

if [ ! -f "$ENV_TEMPLATE" ]; then
	fail "the tracked env template is missing: it is what setup-env.sh materializes every docker/.env.<env> from"
elif template_declares "$KEY"; then
	pass "the template declares $KEY, so a new environment can be configured instead of only defaulting"
	check_equal "and leaves it blank: the environment that prints a claim block is the one that says so" \
		"" "$(template_value_of "$KEY")"
else
	fail "the template never declares $KEY: a new environment is born with the key absent, which reads as the same 404 as a deployment that chose it, and nothing prompts the operator to set it"
fi

# ------------------------------------------
# 5. The page a QR opens still exists at the path Java states once.
# ------------------------------------------
echo "== 5. the QR's target still exists where the SVGs point"

assert_file_contains "the claim path is stated once in Java" \
	"$TICKET_PROPERTIES" 'CLAIM_PATH = "/factura"'
assert_file_contains "and the SPA serves that route, so a printed QR opens a page and not a 404 of the app" \
	"$APP_ROUTES" "factura/:companyId/:claimToken"

# ------------------------------------------
# 6. Blank still answers 404, and it is the presence check that decides.
# ------------------------------------------
echo "== 6. a blank base URL stays a 404 and not an error"

assert_file_contains "the endpoint refuses with notFound when no public page is configured" \
	"$SALES_ORDER_CONTROLLER" "ticketProperties.isPresent()"
assert_file_contains "and it still requires a claimable sale first" \
	"$SALES_ORDER_CONTROLLER" "ticket.isClaimable()"

# ------------------------------------------
# Result
# ------------------------------------------
echo ""
echo "=========================================="
if [ "$FAIL_COUNT" -gt 0 ]; then
	printf 'FAILED: %s assertion(s) passed, %s failed\n' "$PASS_COUNT" "$FAIL_COUNT"
	exit 1
fi
printf 'OK: %s assertion(s) passed\n' "$PASS_COUNT"
exit 0

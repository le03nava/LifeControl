# API heap headroom: the heap is a fraction of the container limit

**Status**: implemented — the API sizes its heap with `-XX:MaxRAMPercentage=60` under a `1g` container
limit, and `dockerfile-hardening.test.sh` freezes the pair. What remains is the same defect in
`api-gateway`, which is its own unit.

## Specs

S1 — The API's heap is a **fraction** of its container limit, never the limit itself: `JAVA_OPTS`
carries `-XX:MaxRAMPercentage=60` and `-Xms128m`, and no absolute `-Xmx` competes with it.

S2 — The API's container limit is `1g` in the base compose default **and** in `docker/.env.template`,
because `setup-env.sh` materializes the template into every `.env.<env>` and a value there therefore
shadows the compose default. Moving only the compose default is inert.

S3 — `dockerfile-hardening.test.sh` fails when fewer than 256MiB are left outside the heap at the limit
the stack actually ships, and fails when a second `ENV JAVA_OPTS` could win.

S4 — `api-gateway` keeps its absolute `-Xmx512m` under a 512m limit here. The suite and `AGENTS.md`
state that, rather than leaving it implied.

## Tasks

| ID | Spec | Route | Commit |
| --- | --- | --- | --- |
| T1 | S1, S3 | inline | this PR |
| T2 | S2 | inline, the template line by the owner | this PR |
| T3 | S4 | inline | this PR |

## Log

L1 — "los 3" (the owner authorizing the three fixes proposed after the diagnosis).

L2 — "puedes revisar si esta arriba el stack de dev", the question that exposed the crash loop.

L3 — Diagnosis, measured: `constraint=CONSTRAINT_MEMCG`,
`oom_memcg=/system.slice/docker-<id>.scope`, `task=java`, `anon-rss:518056kB` against a `memory.max`
of 536870912; 394 restarts; `Started LifeControlApplication` never logged; healthcheck
`wget: can't connect to remote host: Connection refused`. The image pinned `-Xms256m -Xmx512m` while
the compose service capped the container at 512m, so the heap could claim the whole cgroup.

L4 — Runtime proof that the diagnosis was the margin and not the application:
`docker update --memory 1g` on the running container made it report `Up (healthy)` in 54 s with no new
restarts, without touching code.

L5 — Verification: the 35 suites in `docker/scripts/tests/` pass; `dockerfile-hardening` reports
`24 passed, 0 failed`, including `a 1g limit leaves 410MiB outside the 614MiB heap`.

L6 — An independent verifier (Risk item 5, delivery and environment) found two defects in the first
draft, both fixed before the commit: a comment that said "256m of initial heap" next to `-Xms128m`, and
a test that validated the percentage without checking the limit the stack ships, so 60% of 256m passed.

L7 — The owner edited `docker/.env.template` by hand: the harness path guard blocks `.env*` paths for
the agent, so that one line is a human step in this repository.

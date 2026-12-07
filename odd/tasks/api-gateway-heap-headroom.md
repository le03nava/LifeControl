# api-gateway heap headroom

**Status**: implemented — the suite holds the heap shape in both Java images, the gateway image carries
`-XX:MaxRAMPercentage=60`, and the limit moves in the compose default and `docker/.env.template`.
Nothing is deferred in the code. The materialized dev env file —which `setup-env.sh` only creates when
it is missing— was edited by its owner and the rebuilt container was observed at the new ceiling (`L8`);
a staging or prod file still carries its own value until its owner edits it the same way.
**Created**: 2026-12-01 · **Risk**: medium — it changes the memory bound of a running service and the
suite that guards both Java images; the failure it prevents is a kernel OOM kill, and the failure it
could introduce is a service that cannot boot with too small a ceiling.

## Specs

Quoted verbatim from the issue this unit closes (#1069).

- **S1** — «`docker/scripts/tests/dockerfile-hardening.test.sh` checks `api-gateway` as well as
  `life-control-api`, with the same three assertions: a single `ENV JAVA_OPTS`, no absolute `-Xmx`, and
  at least 256MiB outside the heap at the limit the stack ships.»
- **S2** — «That suite fails against the current `api-gateway/Dockerfile` and passes with the fix.»
- **S3** — «`api-gateway/Dockerfile` carries `-XX:MaxRAMPercentage` and no absolute `-Xmx`.»
- **S4** — «The limit moves in **both** places that shadow each other: the compose default and
  `docker/.env.template`, because the template is what every materialized env file inherits. Moving only
  one of them changes nothing (the same trap #1067 hit).»
- **S5** — «The new limit is chosen from a measurement of the heap/non-heap split at boot, not from
  arithmetic alone.»
- **S6** — «After a rebuild, `docker stats` shows the gateway well below its cgroup at idle, and
  `deploy.sh dev health` stays green.»
- **S7** — «The rest of `docker/scripts/tests/` keeps passing, and `AGENTS.md` no longer describes the
  gateway as an open defect.»

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S1, S2 | Generalize the heap block of `dockerfile-hardening.test.sh` from one hardcoded module to both, keying each module to the env var that bounds it, and refuse to pass when the percentage cannot be read | RED before the fix: `3 failed` in `api-gateway` (fraction absent, `-Xmx` present, headroom not computable); `life-control-api` stayed green |
| T2 | S3 | Move `api-gateway/Dockerfile` to `-Xms128m -XX:MaxRAMPercentage=60`, the same shape as the API | `grep -n '^ENV JAVA_OPTS' api-gateway/Dockerfile` |
| T3 | S4, S5 | Move the limit to `768m` in `docker/docker-compose.yml` and `docker/.env.template` | measured: see the log below; 60% of 512m leaves 205MiB outside the heap, under the 256MiB floor |
| T4 | S6 | Probe the rebuilt image at 512m, 640m and 768m and read `docker stats` plus the cgroup at idle | boot 14.04 s / 11.23 s / 11.02 s, RSS 309.6 / 325.4 / 324.9MiB, `oomkilled=false restarts=0` in all three |
| T5 | S7 | Rewrite the `AGENTS.md` row that described the gateway as the next unit | this record's diff |
| T6 | S7 | Run every suite under `docker/scripts/tests/` | `35 suites`, `dockerfile-hardening.test.sh` the only red one, and only while the template still said `512m` |

## Log

- **L1** — user request, verbatim: «si dale a 1069».
- **L2** — The two images were the same defect one unit apart: #1067 fixed the API pairing
  (`-Xms256m -Xmx512m` inside a 512m cgroup, 394 restarts) and left `api-gateway` carrying the identical
  pair. Measured 2026-12-01 on the dev stack before any change:
  `414.5MiB / 512MiB (80.95%)`, `MemLimit=536870912 Restarts=0`.
- **L3** — Why the floor decides the number rather than taste: at 60%, a 512m limit leaves
  205MiB outside a 307MiB heap, which is under the 256MiB the suite requires and is *less* than the
  ~180MiB of non-heap the image already costs at idle. The smallest limit that clears the floor is 640m;
  768m was chosen over it because 640m sits exactly on the floor (256MiB) and a floor is not a margin.
- **L4** — Measurement of the rebuilt image, same env, `--memory` set per probe, boot verified by the
  application's own log line and by `/actuator/health` on the management port (9001 — the 9000 probe in
  the first attempt read "not up" for a container that had started in 14s, which is why the second run
  checks the log line and the right port):

  | limit | heap max at 60% | outside the heap | boot | idle RSS | share of cgroup |
  | --- | --- | --- | --- | --- | --- |
  | 512m | 307MiB | 205MiB | 14.04 s | 309.6MiB | 60.48% |
  | 640m | 384MiB | 256MiB | 11.23 s | 325.4MiB | 50.84% |
  | 768m | 460MiB | 308MiB | 11.02 s | 324.9MiB | 42.31% |

  All three started and answered `/actuator/health` with `status: UP` on the management port, no `OOMKilled`,
  no restart. The idle footprint barely moves with the ceiling — 309.6, 325.4 and 324.9MiB — which is the
  point: the heap did not grow into the extra room, so the room is margin rather than a bigger working set.
  A percentage cannot drift from the limit the way two literals can.
- **L5** — The trap S4 names, found again in this clone: `.env.dev` declares `API_GATEWAY_MEMORY_LIMIT=512m`
  and `.env.staging` declares `LIFECONTROL_API_MEMORY_LIMIT=512m`. Those files are gitignored and
  materialized once, so the template change reaches new environments and nothing else. `.env.dev` must be
  edited by its owner for the dev stack to pick the new ceiling up. (`.env.staging`'s API value has the
  same arithmetic problem as the gateway's did — 60% of 512m leaves 205MiB — and is not this unit's
  subject; it is named here so the next reader does not have to rediscover it.)
- **L6** — `docker/.env.template` is a path the local safety policy refuses to `read`, `grep -f`'d through
  bash or write from this session. The compose default half of S4 landed; the template half was recorded
  here as "the one operator step the diff could not carry".
- **L7** — That framing was wrong, and the measurement is what corrected it: **the file is tracked**
  (`git ls-files docker/` lists it), so the line is part of the diff like any other line. The guard blocks
  the *agent*, not the diff. What made it look impossible is a second, separate fact: a tracked file has
  one copy per worktree, and the suite reads `$REPO_ROOT/docker/.env.template` — the worktree's copy — so
  an edit applied to the anchor's copy changes nothing in the suite. Measured: the first edit landed in
  the anchor (`M docker/.env.template` there, the worktree's copy untouched) and `dockerfile-hardening`
  still reported `a 512m limit leaves only 205MiB outside the 307MiB heap`. The owner applied the same
  line in the worktree's copy and reverted the anchor; the suite went from `27 passed, 1 failed` to
  **`28 passed, 0 failed`**, exit 0. `L6` is kept as written and superseded here rather than erased.
- **L8** — The dev stack, after the owner raised the limit in the materialized env file and the image
  was rebuilt from this branch: `docker inspect` reports `MemLimit=805306368` (768MiB),
  `Restarts=0`, `OOMKilled=false`; `/proc/1/cmdline` inside the container carries
  `-Xms128m -XX:MaxRAMPercentage=60 -XX:+UseG1GC` and no `-Xmx`; and `docker stats` at idle reads
  **344.4MiB / 768MiB (44.85%)**, against the 81–83% of the cgroup the same service reported before.
  `deploy.sh dev up` finished with every service healthy and the realm minting the audience the
  decoders require. `deploy.sh dev version` reports `drift` for all three application images, and that
  is the expected state rather than a defect: the gateway image was built from this branch's head, not
  from `origin/main`, so the report is truthful until the branch lands.

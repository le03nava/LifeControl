-- ============================================
-- V118 — Seed Data: SALESREPORT, the process the period cut's controller derives
-- ============================================
-- The activity audit aspect derives the process name from the controller's package segment after
-- `com.lifecontrol.api.` (uppercased) — `salesreport.controller` -> SALESREPORT — and
-- `ActivityLogService.save` discards any entry whose process is absent from `activity_processes`, with
-- only a WARN. A discarded entry and a request that produced none print the same thing, which is why
-- the seed is not optional and not a follow-up.
--
--   SALESREPORT -> `salesreport/controller` (the read-only sales cut, under
--                  `/api/companies/{companyId}/sales-reports/period-cut`), added by `T2` of
--                  `odd/tasks/sales-report-period-cut.md`, S1.
--
-- `ActivityLogIntegrationTest` derives that name by scanning the production `@RestController` packages
-- with the same `ProcessNameResolver` the aspect calls, so the guard reports the omission as
-- "activity process 'SALESREPORT' should be seeded". A report suite alone does not see it: none of the
-- `salesreport` tests loads the audit guard, so the seed exists for the full suite and for the audit
-- trail, not for the report's own evidence.
--
-- Data only: this file seeds vocabulary, not schema. Nothing in it is read by the report's two
-- statements, and a deployment that already ran the migrations up to the report's slice still needs
-- this row.
--
-- Idempotent: guarded on the natural key (name), the same shape `V4`, `V16`, `V27`, `V78`, `V91` and
-- `V101` use.
-- ============================================

INSERT INTO activity_processes (id, name, created_at)
SELECT gen_random_uuid(), 'SALESREPORT', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM activity_processes WHERE name = 'SALESREPORT');

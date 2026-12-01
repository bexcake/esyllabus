#!/usr/bin/env bash
# Read-only diagnostics; no credentials, employee names or raw Bridge payloads are printed.
set -euo pipefail
date -Is
docker exec esyllabus-app sh -c 'for name in DU_ENABLED DU_CACHE_ENABLED DU_CACHE_REFRESH_INTERVAL DU_CACHE_REFRESH_CRON DU_CACHE_FAILURE_COOLDOWN DU_CACHE_DATASET_VERSION; do printf "%s=" "$name"; printenv "$name" || true; done; if [ -n "${DU_SYNC_BEARER_TOKEN:-}" ]; then echo DU_SYNC_BEARER_TOKEN=configured; else echo DU_SYNC_BEARER_TOKEN=not_configured; fi'
docker exec -i esyllabus-postgres sh -c 'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
BEGIN READ ONLY;
SELECT id, refreshed_at, expires_at, expires_at < now() AS expired
FROM du_cache_entries WHERE id = 'reference-data-v3';
SELECT role, du_deleted_at IS NULL AND coalesce(du_employment_active, true) AS active,
       count(*) AS employees, count(*) FILTER (WHERE du_user_id IS NULL) AS missing_user_id,
       min(du_synced_at) AS oldest_sync, max(du_synced_at) AS newest_sync
FROM staff_profiles WHERE du_employee_id IS NOT NULL GROUP BY role, active ORDER BY role, active;
SELECT count(*) AS courses, count(*) FILTER (WHERE du_deleted_at IS NULL) AS visible,
       min(du_synced_at) AS oldest_sync, max(du_synced_at) AS newest_sync FROM courses;
SELECT count(*) AS saved_syllabi FROM syllabi;
COMMIT;
SQL
docker logs --since 72h esyllabus-app 2>&1 | sed -n '/digital_university_sync_/p' | sed -E 's/message=.*/message=[redacted]/' | tail -n 40

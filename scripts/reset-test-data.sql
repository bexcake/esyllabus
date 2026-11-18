-- One-time pre-production reset. Run only through bridge-cutover.sh after backup.
-- No CASCADE: unexpected foreign keys must stop the reset.
BEGIN;
SET LOCAL lock_timeout = '10s';
TRUNCATE TABLE
    library_request_items, library_requests, syllabi,
    staff_assignments, staff_profiles, du_programs, schools,
    courses, du_cache_entries, megapro_cache;
COMMIT;

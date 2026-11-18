#!/usr/bin/env bash
# One-time reset of ALL current application data, after deploying this version.
# Default is read-only inventory. Explicit --reset-all-test-data enables cutover.
set -Eeuo pipefail
umask 077
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
app_dir="$(cd -- "$script_dir/.." && pwd)"
cd -- "$app_dir"
compose=(docker compose -f docker-compose.prod.yml --env-file .env)
for command in docker curl python3 sha256sum mktemp; do command -v "$command" >/dev/null; done
"${compose[@]}" config --quiet
db_sql() {
  "${compose[@]}" exec -T postgres sh -c 'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"' sh "$@"
}
inventory() {
  db_sql -P pager=off -c "SELECT 'syllabi' AS table_name, count(*) AS rows FROM syllabi
    UNION ALL SELECT 'library_requests', count(*) FROM library_requests
    UNION ALL SELECT 'library_request_items', count(*) FROM library_request_items
    UNION ALL SELECT 'staff_profiles', count(*) FROM staff_profiles
    UNION ALL SELECT 'staff_assignments', count(*) FROM staff_assignments
    UNION ALL SELECT 'schools', count(*) FROM schools
    UNION ALL SELECT 'du_programs', count(*) FROM du_programs
    UNION ALL SELECT 'courses', count(*) FROM courses
    UNION ALL SELECT 'du_cache_entries', count(*) FROM du_cache_entries
    UNION ALL SELECT 'megapro_cache', count(*) FROM megapro_cache;"
}
inventory
if [[ "${1:-}" != --reset-all-test-data || $# != 1 ]]; then
  echo 'Inventory only. No data changed.'
  echo 'If ALL rows listed above are test data, run with --reset-all-test-data.'
  exit 0
fi

token="${DU_SMOKE_TOKEN:-}"
unset DU_SMOKE_TOKEN
if [[ -z "$token" ]]; then
  read -r -s -p 'Fresh production DU token (input hidden): ' token
  printf '\n'
fi
[[ "$token" =~ ^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$ ]] || {
  echo 'Expected a JWT without the Bearer prefix.' >&2; exit 1;
}
stamp="$(date -u +%Y%m%dT%H%M%SZ)-$$"
backup_dir="${BACKUP_ROOT:-$HOME/esyllabus-backups}/bridge-$stamp"
mkdir -p -- "$backup_dir"
backup_dir="$(cd -- "$backup_dir" && pwd)"
scratch="$(mktemp -d)"
printf 'header = "Authorization: Bearer %s"\n' "$token" > "$scratch/auth.conf"
unset token
maintenance="esyllabus-cutover-$stamp"
verify_db="esyllabus_verify_$(date -u +%Y%m%d%H%M%S)_$$"
backup_verified=false
database_changed=false
app_stopped=false
verify_created=false
completed=false
cutover_committed=false
postgres_id="$("${compose[@]}" ps -q postgres)"
[[ -n "$postgres_id" ]] || { echo 'PostgreSQL is not running.' >&2; exit 1; }

cleanup() {
  result=$?
  trap - EXIT INT TERM
  set +e
  docker rm -f "$maintenance" >/dev/null 2>&1
  if [[ "$verify_created" == true ]]; then
    "${compose[@]}" exec -T postgres sh -c 'dropdb --if-exists -U "$POSTGRES_USER" "$1"' sh "$verify_db"
  fi
  if [[ "$cutover_committed" != true && "$database_changed" == true ]]; then
    echo "Cutover failed. Restoring the verified backup: $backup_dir/database.dump" >&2
    "${compose[@]}" stop app >/dev/null
    if [[ "$backup_verified" == true ]] && "${compose[@]}" exec -T postgres sh -c \
      'exec pg_restore --exit-on-error --clean --if-exists --no-owner --no-acl -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
      < "$backup_dir/database.dump"; then
      echo 'Original database restored.' >&2
    else
      echo 'RESTORE FAILED. Application remains stopped; retain the backup and contact the administrator.' >&2
      app_stopped=false
      result=1
    fi
  fi
  if [[ "$app_stopped" == true ]]; then
    "${compose[@]}" up -d --no-deps app || result=1
  fi
  rm -f -- "$scratch/auth.conf" "$scratch/status.json" "$scratch/health.json"
  rmdir -- "$scratch"
  exit "$result"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

echo "Backup directory: $backup_dir"
cp -- .env "$backup_dir/env.backup"
cp -- docker-compose.prod.yml "$backup_dir/compose.backup.yml"
"${compose[@]}" images -q app > "$backup_dir/app-image.txt"
app_stopped=true
"${compose[@]}" stop app
"${compose[@]}" exec -T postgres sh -c \
  'exec pg_dump --format=custom --no-owner --no-acl -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  > "$backup_dir/database.dump"
[[ -s "$backup_dir/database.dump" ]]
(cd -- "$backup_dir" && sha256sum database.dump > SHA256SUMS && sha256sum -c SHA256SUMS)
"${compose[@]}" exec -T postgres sh -c 'createdb -U "$POSTGRES_USER" "$1"' sh "$verify_db"
verify_created=true
"${compose[@]}" exec -T postgres sh -c \
  'exec pg_restore --exit-on-error --no-owner --no-acl -U "$POSTGRES_USER" -d "$1"' sh "$verify_db" \
  < "$backup_dir/database.dump"
backup_verified=true
"${compose[@]}" exec -T postgres sh -c 'dropdb -U "$POSTGRES_USER" "$1"' sh "$verify_db"
verify_created=false
inventory > "$backup_dir/before.txt"

# The temporary backend exposes only a loopback port; user traffic cannot write
# while the preflight, reset, or automatic rollback is running.
database_changed=true
"${compose[@]}" run -d --no-deps --name "$maintenance" -p 127.0.0.1::8080 \
  -e MEGAPRO_DEMO_DATA_ENABLED=false -e MEGAPRO_SYNC_ENABLED=false \
  -e MEGAPRO_DB_SYNC_ON_STARTUP=false app > /dev/null
binding="$(docker port "$maintenance" 8080/tcp)"
base_url="http://127.0.0.1:${binding##*:}"
wait_health() {
  local deadline=$((SECONDS + 180))
  while (( SECONDS < deadline )); do
    if curl --fail --silent --max-time 5 "$base_url/actuator/health" > "$scratch/health.json"; then return; fi
    sleep 3
  done
  echo 'Backend did not become healthy.' >&2; return 1
}
wait_snapshot() {
  local deadline=$((SECONDS + ${SYNC_WAIT_SECONDS:-900}))
  while (( SECONDS < deadline )); do
    curl --fail --silent --show-error --max-time 30 --config "$scratch/auth.conf" \
      "$base_url/api/directory/sync-status" > "$scratch/status.json"
    if python3 "$script_dir/check-bridge-status.py" "$scratch/status.json"; then return; else
      local result=$?
      [[ "$result" == 2 ]] || return "$result"
    fi
    sleep 5
  done
  echo 'Timed out waiting for Bridge.' >&2; return 1
}
wait_health
# Force a fresh response even if the previous 24-hour marker was still valid.
db_sql -c "UPDATE du_cache_entries SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 day';" >/dev/null
wait_snapshot
cp -- "$scratch/status.json" "$backup_dir/preflight-snapshot.json"
fixture_count="$(db_sql -Atc "SELECT count(*) FROM staff_profiles WHERE du_deleted_at IS NULL AND lower(email) LIKE '%@ss.ss';")"
[[ "$fixture_count" == 0 ]] || { echo 'Bridge still returns known test employee addresses (@ss.ss).' >&2; exit 1; }

docker stop "$maintenance" >/dev/null
db_sql < "$script_dir/reset-test-data.sql"
docker start "$maintenance" >/dev/null
binding="$(docker port "$maintenance" 8080/tcp)"
base_url="http://127.0.0.1:${binding##*:}"
wait_health
wait_snapshot
cp -- "$scratch/status.json" "$backup_dir/after-snapshot.json"
remaining="$(db_sql -Atc "SELECT (SELECT count(*) FROM syllabi) + (SELECT count(*) FROM library_requests) + (SELECT count(*) FROM library_request_items) + (SELECT count(*) FROM megapro_cache);")"
[[ "$remaining" == 0 ]] || { echo 'Test artifacts remain after reset.' >&2; exit 1; }
fixture_count="$(db_sql -Atc "SELECT count(*) FROM staff_profiles WHERE lower(email) LIKE '%@ss.ss';")"
[[ "$fixture_count" == 0 ]] || { echo 'Known test employees reappeared.' >&2; exit 1; }
for path in /api/me /api/directory/schools /api/directory/programs /api/courses /api/library/disciplines; do
  curl --fail --silent --show-error --max-time 30 --config "$scratch/auth.conf" "$base_url$path" > /dev/null
done
inventory > "$backup_dir/after.txt"
docker stop "$maintenance" >/dev/null
# Hibernate @Lob fields use PostgreSQL large objects. Remove only orphaned ones.
"${compose[@]}" exec -T postgres sh -c 'exec vacuumlo -U "$POSTGRES_USER" "$POSTGRES_DB"'
# Once public traffic is admitted, never overwrite possible new user writes
# with an automatic rollback. Retain the verified backup for manual recovery.
cutover_committed=true
"${compose[@]}" up -d --no-deps app
binding="$("${compose[@]}" port app 8080)"
base_url="http://127.0.0.1:${binding##*:}"
wait_health
wait_snapshot
[[ "$("${compose[@]}" ps -q postgres)" == "$postgres_id" ]]
completed=true
app_stopped=false
echo "Cutover complete. Verified backup and before/after evidence: $backup_dir"

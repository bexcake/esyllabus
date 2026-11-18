#!/usr/bin/env bash
# Runs ONLY against the explicitly named disposable project prepared by the Python helper.
set -Eeuo pipefail
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
cd -- "$root/target/bridge-cutover-test"
export PATH="$PWD/bin:$PATH"
export BACKUP_ROOT="$PWD/backups"
export SYNC_WAIT_SECONDS=180
compose=(docker compose -f docker-compose.prod.yml --env-file .env)
[[ "$("${compose[@]}" config --format json | python3 -c 'import sys,json; print(json.load(sys.stdin)["name"])')" == esyllabus-bridge-cutover-test ]]
mkdir -p results
deadline=$((SECONDS + 180))
until curl --fail --silent http://127.0.0.1:18084/actuator/health >/dev/null; do
  ((SECONDS < deadline)); sleep 3
done
export DU_SMOKE_TOKEN="$(cat fixture-token.txt)"
bash scripts/bridge-smoke.sh http://127.0.0.1:18084 > results/baseline.log 2>&1
db() { "${compose[@]}" exec -T postgres psql -X -v ON_ERROR_STOP=1 -U fixture -d cutover_fixture "$@"; }
seed() {
  db <<'SQL'
DELETE FROM library_request_items WHERE request_id='synthetic-old-request';
DELETE FROM library_requests WHERE id='synthetic-old-request';
DELETE FROM syllabi WHERE id='synthetic-old-syllabus';
DELETE FROM schools WHERE id='7777';
INSERT INTO syllabi (id,code,content_json,created_at,updated_at,owner_email,program,progress,sections_completed,sections_total,status,title)
VALUES ('synthetic-old-syllabus','OLD',lo_from_bytea(0,convert_to('{}','UTF8')),now(),now(),'old@example.test','Test',0,0,1,'DRAFT','Old synthetic syllabus');
INSERT INTO library_requests (id,created_at,updated_at,department,director_username,education_level,request_date,requester_name,requester_username,school_id,school_name,status,syllabus_id)
VALUES ('synthetic-old-request',now(),now(),'Test','old@example.test','Bachelor',CURRENT_DATE,'Old','old@example.test','7777','Test','DRAFT','synthetic-old-syllabus');
INSERT INTO library_request_items (request_id,course_number,discipline,educational_program,line_number,literature_type,quantity,title,trimester)
VALUES ('synthetic-old-request',1,'Test','Test',1,'Textbook',1,'Test','1');
INSERT INTO schools (id,code,name,director_username) VALUES ('7777','SYNTHETIC-OLD','Old synthetic school','old@example.test');
SQL
}
seed > results/seed.log
bash scripts/bridge-cutover.sh > results/inventory.log 2>&1
[[ "$(db -Atc 'SELECT count(*) FROM syllabi')" == 1 ]]
bash scripts/bridge-cutover.sh --reset-all-test-data > results/success.log 2>&1
[[ "$(db -Atc 'SELECT count(*) FROM syllabi')" == 0 ]]
[[ "$(db -Atc 'SELECT count(*) FROM library_requests')" == 0 ]]
[[ "$(db -Atc 'SELECT count(*) FROM library_request_items')" == 0 ]]
[[ "$(db -Atc "SELECT count(*) FROM schools WHERE id='7777'")" == 0 ]]
echo 'PASS: read-only inventory, verified backup, full reset, fresh import, authenticated endpoints.'
seed > results/seed-rollback.log
printf 'fail-after-first-%s' "$(date +%s)" > control.json
if bash scripts/bridge-cutover.sh --reset-all-test-data > results/rollback.log 2>&1; then
  echo 'Expected a failed import and automatic restore.' >&2; exit 1
fi
[[ "$(db -Atc 'SELECT count(*) FROM syllabi')" == 1 ]]
[[ "$(db -Atc 'SELECT count(*) FROM library_requests')" == 1 ]]
[[ "$(db -Atc 'SELECT count(*) FROM library_request_items')" == 1 ]]
[[ "$(db -Atc "SELECT count(*) FROM schools WHERE id='7777'")" == 1 ]]
[[ "$(db -Atc "SELECT convert_from(lo_get(content_json),'UTF8') FROM syllabi WHERE id='synthetic-old-syllabus'")" == '{}' ]]
grep -q 'Original database restored' results/rollback.log
printf normal > control.json
echo 'PASS: upstream failure after reset restores the original database, including large objects and user artifacts.'
unset DU_SMOKE_TOKEN

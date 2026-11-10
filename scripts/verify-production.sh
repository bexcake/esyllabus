#!/usr/bin/env bash
set -Eeuo pipefail
base_url="${1:?Backend URL is required}"
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
python3 "$script_dir/verify-backend-deployment.py" "$base_url" "${DEPLOY_REVISION:?}"
docker inspect -f '{{.Id}}|{{.State.StartedAt}}' esyllabus-postgres > "$DEPLOY_VERIFICATION_DIR/postgres-after.txt"
cmp --silent "$DEPLOY_VERIFICATION_DIR/postgres-before.txt" "$DEPLOY_VERIFICATION_DIR/postgres-after.txt"
docker exec -i esyllabus-postgres sh -c 'exec psql -X -At -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$DEPLOY_VERIFICATION_DIR/counts-after.json" <<'SQL'
SELECT json_build_object('syllabi', (SELECT count(*) FROM syllabi), 'library_requests', (SELECT count(*) FROM library_requests));
SQL
docker exec -i esyllabus-postgres sh -c 'exec psql -X -At -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL' | grep -qx t
SELECT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'syllabi' AND column_name = 'section_policy_json')
AND EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'syllabus_section_policies');
SQL
python3 - "$DEPLOY_VERIFICATION_DIR" <<'PY'
import json,sys
from pathlib import Path
root=Path(sys.argv[1])
before=json.loads((root/'counts-before.json').read_text())
after=json.loads((root/'counts-after.json').read_text())
for table,count in before.items():
    if after[table] < count:
        raise SystemExit('Stored document count decreased: '+table)
print('DATABASE_VERIFIED postgres_not_restarted=true counts_before='+json.dumps(before)+' counts_after='+json.dumps(after))
PY

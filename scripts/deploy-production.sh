#!/usr/bin/env bash
# CI deployment of the existing installation. Runtime secrets stay on the server.
set -Eeuo pipefail
umask 077
release_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
app_dir="${1:-/opt/esyllabus}"
[[ "${CI_COMMIT_BRANCH:-}" == main ]] || { echo 'Production deployment requires main.' >&2; exit 1; }
[[ "${CI_COMMIT_SHA:-}" =~ ^[0-9a-f]{40}$ ]] || { echo 'Missing deployment revision.' >&2; exit 1; }
cd -- "$release_dir"
[[ "$(git rev-parse HEAD)" == "$CI_COMMIT_SHA" ]]
[[ "$app_dir" == /opt/esyllabus && "$(readlink -f "$app_dir")" == "$app_dir" ]]
[[ -r "$app_dir/.env" && -w "$app_dir/.env" && -w "$app_dir" ]]
for command in docker curl rsync tar sha256sum python3; do command -v "$command" >/dev/null; done

# Do not silently roll back source files installed on the server outside Git.
while IFS= read -r -d '' file; do
  relative="${file#"$app_dir/"}"
  [[ -f "$release_dir/$relative" ]] || {
    echo "Deployment would omit an existing backend source file: $relative" >&2; exit 1;
  }
done < <(find "$app_dir/src/main" -type f \( -name '*.java' -o -name '*.properties' \) -print0)

verification_dir="/home/gitlab-runner/esyllabus-ops/verification-${CI_JOB_ID}"
mkdir -p -- "$verification_dir"
docker exec -i esyllabus-postgres sh -c 'exec psql -X -At -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$verification_dir/counts-before.json" <<'SQL'
SELECT json_build_object('courses', (SELECT count(*) FROM courses), 'syllabi', (SELECT count(*) FROM syllabi), 'library_requests', (SELECT count(*) FROM library_requests));
SQL
docker inspect -f '{{.Id}}|{{.State.StartedAt}}' esyllabus-postgres > "$verification_dir/postgres-before.txt"

# Only tracked source is checksummed. No runtime .env or CI credentials enter the release.
git ls-files -z | xargs -0 sha256sum > MANIFEST.sha256
export DEPLOY_VERIFICATION_DIR="$verification_dir"
export DEPLOY_VERIFY_SCRIPT="$release_dir/scripts/verify-production.sh"
export DEPLOY_REVISION="$CI_COMMIT_SHA"
export BACKUP_ROOT=/home/gitlab-runner/esyllabus-backups
bash "$release_dir/scripts/install-bridge-release.sh" "$app_dir"

printf '%s\n' "$CI_COMMIT_SHA" > "$app_dir/.deployed-revision"
chmod 600 "$app_dir/.deployed-revision"
printf 'DEPLOYMENT_VERIFIED revision=%s\n' "$CI_COMMIT_SHA"
docker ps --filter name=esyllabus --format '{{.Names}}|{{.Image}}|{{.Status}}'

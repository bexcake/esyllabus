#!/usr/bin/env bash
# Run from an independently extracted, checksummed release. Keeps PostgreSQL running.
set -Eeuo pipefail
umask 077
release_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
app_dir="${1:-/opt/esyllabus}"
for command in docker curl rsync tar sha256sum; do command -v "$command" >/dev/null; done
[[ -d "$app_dir" && -f "$app_dir/.env" && -f "$app_dir/docker-compose.prod.yml" ]] || {
  echo "Existing deployment not found: $app_dir" >&2; exit 1;
}
app_dir="$(cd -- "$app_dir" && pwd)"
[[ "$release_dir" != "$app_dir" ]] || { echo 'Extract the release into a separate staging directory.' >&2; exit 1; }
[[ "$release_dir/" != "$app_dir/"* && "$app_dir/" != "$release_dir/"* ]] || {
  echo 'Release staging and live deployment must not contain one another.' >&2; exit 1;
}
[[ -w "$app_dir" ]] || { echo 'No write access to the deployment directory; run with sufficient permissions.' >&2; exit 1; }
cd -- "$release_dir"
sha256sum -c MANIFEST.sha256 > /dev/null
project="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' esyllabus-app)"
[[ -n "$project" && "$project" != '<no value>' ]]
[[ "$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' esyllabus-app)" == app ]]
[[ "$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' esyllabus-postgres)" == "$project" ]]
[[ "$(docker inspect -f '{{.State.Running}}' esyllabus-postgres)" == true ]]
postgres_id="$(docker inspect -f '{{.Id}}' esyllabus-postgres)"
if [[ -v DU_JWT_SECRET ]]; then
  previous_du_jwt_secret="$(docker exec esyllabus-app sh -c 'printf "%s" "${DU_JWT_SECRET:-}"')"
fi
old_image="$(docker inspect -f '{{.Image}}' esyllabus-app)"
old_image_name="$(docker inspect -f '{{.Config.Image}}' esyllabus-app)"
[[ "$old_image_name" != *@* && "$old_image_name" != sha256:* ]] || {
  echo 'Deployment uses an immutable image reference; use the documented manual update.' >&2; exit 1;
}
compose=(docker compose -p "$project" -f "$app_dir/docker-compose.prod.yml" --env-file "$app_dir/.env")
staged=(docker compose -p "$project" -f "$release_dir/docker-compose.prod.yml" --env-file "$app_dir/.env")
"${staged[@]}" config --quiet
stamp="$(date -u +%Y%m%dT%H%M%SZ)-$$"
backup_dir="${BACKUP_ROOT:-$HOME/esyllabus-backups}/release-$stamp"
mkdir -p -- "$backup_dir"
backup_dir="$(cd -- "$backup_dir" && pwd)"
[[ "$backup_dir/" != "$app_dir/"* && "$backup_dir/" != "$release_dir/"* ]] || {
  echo 'BACKUP_ROOT must be outside both the live deployment and release staging.' >&2; exit 1;
}
verify_db="esyllabus_release_verify_$(date -u +%Y%m%d%H%M%S)_$$"
verify_created=false
live_changed=false
complete=false
cleanup() {
  result=$?
  trap - EXIT INT TERM
  set +e
  if [[ "$verify_created" == true ]]; then
    docker exec esyllabus-postgres sh -c 'dropdb --if-exists -U "$POSTGRES_USER" "$1"' sh "$verify_db"
  fi
  if [[ "$live_changed" == true && "$complete" != true ]]; then
    echo 'Update failed: restoring the previous source and application image; database is retained.' >&2
    if tar -xzf "$backup_dir/source.tar.gz" -C "$app_dir" \
      && docker image tag "$old_image" "$old_image_name"; then
      if [[ -v previous_du_jwt_secret ]]; then
        export DU_JWT_SECRET="$previous_du_jwt_secret"
      fi
      "${compose[@]}" up -d --no-deps --no-build app || result=1
    else
      echo "Automatic application rollback failed. Backup: $backup_dir" >&2
      result=1
    fi
  fi
  exit "$result"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
docker image tag "$old_image" "esyllabus-rollback:$stamp"
printf '%s\n' "$old_image" > "$backup_dir/app-image.txt"
cp -- "$app_dir/.env" "$backup_dir/env.backup"
tar --exclude='./target' --exclude='./.git' --exclude='./backups' -czf "$backup_dir/source.tar.gz" -C "$app_dir" .
docker exec esyllabus-postgres sh -c 'exec pg_dump -Fc --no-owner --no-acl -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$backup_dir/database.dump"
[[ -s "$backup_dir/database.dump" ]]
(cd -- "$backup_dir" && sha256sum database.dump source.tar.gz > SHA256SUMS && sha256sum -c SHA256SUMS)
docker exec esyllabus-postgres sh -c 'createdb -U "$POSTGRES_USER" "$1"' sh "$verify_db"
verify_created=true
docker exec -i esyllabus-postgres sh -c 'exec pg_restore --exit-on-error --no-owner --no-acl -U "$POSTGRES_USER" -d "$1"' sh "$verify_db" < "$backup_dir/database.dump"
docker exec esyllabus-postgres sh -c 'dropdb -U "$POSTGRES_USER" "$1"' sh "$verify_db"
verify_created=false
build_args=()
if [[ "${DEPLOY_REVISION:-}" =~ ^[0-9a-f]{40}$ ]]; then
  build_args=(--build-arg "APP_REVISION=$DEPLOY_REVISION")
fi
"${staged[@]}" build "${build_args[@]}" app
live_changed=true
rsync -a --exclude='.env' --exclude='target' --exclude='.git' ./ "$app_dir/"
"${compose[@]}" up -d --no-deps --no-build app
binding="$("${compose[@]}" port app 8080)"
base_url="http://127.0.0.1:${binding##*:}"
deadline=$((SECONDS + 180))
until curl --fail --silent --max-time 5 "$base_url/actuator/health" > /dev/null; do
  ((SECONDS < deadline)) || { echo 'Backend health check timed out.' >&2; exit 1; }
  sleep 3
done
[[ "$(docker inspect -f '{{.Id}}' esyllabus-postgres)" == "$postgres_id" ]]
if [[ -n "${DEPLOY_VERIFY_SCRIPT:-}" ]]; then
  bash "$DEPLOY_VERIFY_SCRIPT" "$base_url"
fi
complete=true
echo "Backend updated. Database retained. Verified backup: $backup_dir"
echo 'Next: follow the integration guide included in this release. Application data has not been reset.'

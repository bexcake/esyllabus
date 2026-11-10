#!/usr/bin/env bash
# Usage: bash scripts/bridge-smoke.sh http://127.0.0.1:8084
# DU_SMOKE_TOKEN is optional; otherwise read the real user's JWT without echo.
set -Eeuo pipefail
umask 077
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
base_url="${1:?Pass the local backend URL}"
for command in curl python3 mktemp; do command -v "$command" >/dev/null; done
token="${DU_SMOKE_TOKEN:-}"
unset DU_SMOKE_TOKEN
if [[ -z "$token" ]]; then
  read -r -s -p 'Fresh production DU token (input hidden): ' token
  printf '\n'
fi
[[ "$token" =~ ^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$ ]] || {
  echo 'Expected a JWT without the Bearer prefix.' >&2; exit 1;
}
scratch="$(mktemp -d)"
trap 'rm -f -- "$scratch/auth.conf" "$scratch/status.json"; rmdir -- "$scratch"' EXIT
printf 'header = "Authorization: Bearer %s"\n' "$token" > "$scratch/auth.conf"
unset token
deadline=$((SECONDS + ${SYNC_WAIT_SECONDS:-900}))
while (( SECONDS < deadline )); do
  curl --fail --silent --show-error --max-time 30 --config "$scratch/auth.conf" \
    "${base_url%/}/api/directory/sync-status" > "$scratch/status.json"
  if python3 "$script_dir/check-bridge-status.py" "$scratch/status.json"; then
    # Assert the real account can reach the product, without fixed test IDs/roles.
    for path in /api/me /api/directory/schools /api/directory/programs /api/courses /api/library/disciplines; do
      curl --fail --silent --show-error --max-time 30 --config "$scratch/auth.conf" \
        "${base_url%/}${path}" > /dev/null
    done
    echo 'Bridge snapshot and authenticated product endpoints are ready.'
    exit 0
  else
    result=$?
    [[ "$result" == 2 ]] || exit "$result"
  fi
  sleep 5
done
echo 'Timed out waiting for a complete Bridge snapshot.' >&2
exit 1

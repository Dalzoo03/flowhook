#!/usr/bin/env bash
# Managed PostgreSQL deployment: preserve data, secrets and the previous runnable manifest.
set -euo pipefail
if [[ $# -lt 2 || $# -gt 3 ]]; then echo 'Usage: DEPLOY_DIR=/opt/flowhook deploy-azure.sh app@sha256:digest receiver@sha256:digest [manifest]' >&2; exit 2; fi
for image in "$1" "$2"; do
  if [[ ! "$image" =~ ^[^[:space:]]+@sha256:[a-f0-9]{64}$ ]]; then echo 'Immutable image digests required.' >&2; exit 2; fi
done
: "${DEPLOY_DIR:?Choose the existing managed-DB deployment directory}"
cd "$DEPLOY_DIR"
exec 9>.deploy.lock
flock -n 9 || { echo 'Another deployment is running.' >&2; exit 2; }
work="$(mktemp -d "$DEPLOY_DIR/.deploy.XXXXXX")"
trap 'rm -rf "$work"' EXIT
cp compose.yaml "$work/previous.yaml"
cp "${3:-compose.yaml}" "$work/candidate.yaml"
export FLOWHOOK_APP_IMAGE="$1" FLOWHOOK_RECEIVER_IMAGE="$2"
# env_file paths must resolve beside the active private files, not the temp directory.
compose() { docker compose --project-directory "$DEPLOY_DIR" --project-name flowhook-azure -f "$manifest" "$@"; }
manifest="$work/candidate.yaml"
compose config --quiet
app_id="$(compose ps --all --quiet app)"
receiver_id="$(compose ps --all --quiet receiver)"
previous_app='' previous_receiver=''
if [[ -n "$app_id" && -n "$receiver_id" ]]; then
  previous_app="$(docker inspect --format '{{.Config.Image}}' "$app_id")"
  previous_receiver="$(docker inspect --format '{{.Config.Image}}' "$receiver_id")"
fi
compatible_pair() {
    [[ -n "$1" && -n "$2" ]] || return 1
    [[ "$(docker inspect --format '{{ index .Config.Labels "dev.flowhook.signing-keys" }}' "$1")" == 1 \
       && "$(docker inspect --format '{{ index .Config.Labels "dev.flowhook.signing-keys" }}' "$2")" == 1 ]]
}
compatibility_marker="$DEPLOY_DIR/.endpoint-signing-compatible"
require_compatible=false
if [[ -f "$compatibility_marker" ]] || compatible_pair "$previous_app" "$previous_receiver"; then
    require_compatible=true
fi

ready() {
  local app receiver body binding
  app="$(compose ps --all --quiet app)" || return 1
  receiver="$(compose ps --all --quiet receiver)" || return 1
  [[ -n "$app" && -n "$receiver" ]] || return 1
  binding="$(compose port app 8080)" || return 1
  [[ "$binding" == "127.0.0.1:${APP_PORT:-8080}" || "$binding" == "0.0.0.0:${APP_PORT:-8080}" ]] || return 1
  for _ in {1..60}; do
    for container in "$app" "$receiver"; do
      [[ "$(docker inspect --format '{{.State.Running}}' "$container")" == true ]] || return 1
    done
    if body="$(curl --noproxy '*' --silent --fail --max-time 3 "http://127.0.0.1:${APP_PORT:-8080}/actuator/health/readiness")" \
      && printf '%s' "$body" | python3 -c 'import json,sys;sys.exit(0 if json.load(sys.stdin).get("status")=="UP" else 1)'; then return 0; fi
    sleep 2
  done
  return 1
}
# A failed pull never changes the active manifest or running services.
compose pull app receiver
candidate_compatible=false
if compatible_pair "$FLOWHOOK_APP_IMAGE" "$FLOWHOOK_RECEIVER_IMAGE"; then candidate_compatible=true; fi
if [[ "$require_compatible" == true && "$candidate_compatible" != true ]]; then
    echo 'Refusing an image pair below the endpoint signing compatibility floor.' >&2
    exit 2
fi
if compose up --detach --no-build app receiver && ready; then
    if [[ "$candidate_compatible" == true ]]; then
        mkdir -p "$(dirname "$compatibility_marker")"
        touch "$compatibility_marker"
        chmod 600 "$compatibility_marker"
    fi
  cp "$work/candidate.yaml" "$DEPLOY_DIR/.compose.next"
  printf 'FLOWHOOK_APP_IMAGE=%s\nFLOWHOOK_RECEIVER_IMAGE=%s\n' "$FLOWHOOK_APP_IMAGE" "$FLOWHOOK_RECEIVER_IMAGE" > "$DEPLOY_DIR/.images.next"
  chmod 600 "$DEPLOY_DIR/.compose.next" "$DEPLOY_DIR/.images.next"
  mv "$DEPLOY_DIR/.compose.next" "$DEPLOY_DIR/compose.yaml"
  mv "$DEPLOY_DIR/.images.next" "$DEPLOY_DIR/.env"
  echo 'Deployment ready; immutable images and manifest committed locally.'
  exit 0
fi
if [[ -n "$previous_app" && -n "$previous_receiver" ]]; then
    if [[ "$require_compatible" == true ]] && ! compatible_pair "$previous_app" "$previous_receiver"; then
        echo 'Refusing incompatible rollback; preserve data and inspect this deployment.' >&2
        exit 2
    fi
  export FLOWHOOK_APP_IMAGE="$previous_app" FLOWHOOK_RECEIVER_IMAGE="$previous_receiver"
  manifest="$work/previous.yaml"
  if compose up --detach --no-build --pull never app receiver && ready; then
    echo 'Candidate failed; restored previous images and manifest.' >&2
    exit 1
  fi
  echo 'Rollback also failed; inspect the deployment.' >&2
  exit 2
fi
echo 'First deployment failed; no previous image pair exists.' >&2
exit 1

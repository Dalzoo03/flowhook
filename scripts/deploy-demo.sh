#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 ]]; then
    echo 'Usage: DEMO_PROJECT=<explicit-project> POSTGRES_PASSWORD=<environment> scripts/deploy-demo.sh <app@sha256:digest> <receiver@sha256:digest>' >&2
    exit 2
fi
for image in "$@"; do
    if [[ ! "$image" =~ ^[^[:space:]]+@sha256:[a-f0-9]{64}$ ]]; then
        echo 'Both images must use immutable sha256 digests.' >&2
        exit 2
    fi
done
: "${DEMO_PROJECT:?Choose an explicit demo Compose project}"
: "${POSTGRES_PASSWORD:?Provide the project database password through the environment}"
if [[ ! "$DEMO_PROJECT" =~ ^[a-z0-9][a-z0-9_-]*$ ]]; then
    echo 'DEMO_PROJECT must be a lowercase Compose project name.' >&2
    exit 2
fi
project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$project_root"
export FLOWHOOK_APP_IMAGE="$1" FLOWHOOK_RECEIVER_IMAGE="$2"
compose=(docker compose --env-file /dev/null --project-name "$DEMO_PROJECT" --profile app -f compose.yaml -f infra/compose.images.yaml)
"${compose[@]}" config --quiet

previous_app=''
previous_receiver=''
app_id="$("${compose[@]}" ps --all --quiet app)"
receiver_id="$("${compose[@]}" ps --all --quiet receiver)"
if [[ -n "$app_id" && -n "$receiver_id" ]]; then
    previous_app="$(docker inspect --format '{{.Config.Image}}' "$app_id")"
    previous_receiver="$(docker inspect --format '{{.Config.Image}}' "$receiver_id")"
fi

compatible_pair() {
    [[ -n "$1" && -n "$2" ]] || return 1
    [[ "$(docker inspect --format '{{ index .Config.Labels "dev.flowhook.signing-keys" }}' "$1")" == 1 \
       && "$(docker inspect --format '{{ index .Config.Labels "dev.flowhook.signing-keys" }}' "$2")" == 1 ]]
}
compatibility_marker="${DEMO_STATE_DIR:-$project_root/.local/deploy-state}/$DEMO_PROJECT/endpoint-signing-compatible"
require_compatible=false
if [[ -f "$compatibility_marker" ]] || compatible_pair "$previous_app" "$previous_receiver"; then
    require_compatible=true
fi

ready() {
    local current_app current_receiver container_id binding body
    current_app="$("${compose[@]}" ps --all --quiet app)" || return 1
    current_receiver="$("${compose[@]}" ps --all --quiet receiver)" || return 1
    [[ -n "$current_app" && -n "$current_receiver" ]] || return 1
    binding="$("${compose[@]}" port app 8080)" || return 1
    [[ "$binding" == "127.0.0.1:${APP_PORT:-8080}" ]] || return 1
    for attempt in {1..60}; do
        # An unrelated HTTP listener must not hide a crashed deployment.
        for container_id in "$current_app" "$current_receiver"; do
            [[ "$(docker inspect --format '{{.State.Running}}' "$container_id")" == true ]] || return 1
        done
        if body="$(curl --noproxy '*' --silent --fail --max-time 3 "http://127.0.0.1:${APP_PORT:-8080}/actuator/health/readiness")" \
            && printf '%s' "$body" | grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"'; then
            return 0
        fi
        sleep 2
    done
    return 1
}

# Pull before changing running services, so a missing image leaves the prior version running.
"${compose[@]}" pull app receiver
candidate_compatible=false
if compatible_pair "$FLOWHOOK_APP_IMAGE" "$FLOWHOOK_RECEIVER_IMAGE"; then candidate_compatible=true; fi
if [[ "$require_compatible" == true && "$candidate_compatible" != true ]]; then
    echo 'Refusing an image pair below the endpoint signing compatibility floor.' >&2
    exit 2
fi
if "${compose[@]}" up --detach --no-build app && ready; then
    if [[ "$candidate_compatible" == true ]]; then
        mkdir -p "$(dirname "$compatibility_marker")"
        touch "$compatibility_marker"
        chmod 600 "$compatibility_marker"
    fi
    echo 'Demo is ready. Database and signing volumes were retained.'
    exit 0
fi
if [[ -n "$previous_app" && -n "$previous_receiver" ]]; then
    if [[ "$require_compatible" == true ]] && ! compatible_pair "$previous_app" "$previous_receiver"; then
        echo 'Refusing incompatible rollback; preserve data and inspect this deployment.' >&2
        exit 2
    fi
    export FLOWHOOK_APP_IMAGE="$previous_app" FLOWHOOK_RECEIVER_IMAGE="$previous_receiver"
    "${compose[@]}" up --detach --no-build --pull never app
    if ready; then
        echo 'New version failed readiness; restored the previous local images.' >&2
    else
        echo 'Rollback also failed readiness; inspect this project before taking further action.' >&2
    fi
else
    echo 'First deployment failed readiness; no previous image pair exists to restore.' >&2
fi
exit 1

#!/usr/bin/env python3
"""Deploy immutable GHCR images using Azure OIDC and protected managed Run Command parameters."""
import argparse
import base64
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import uuid

ROOT = Path(__file__).resolve().parents[1]


def payload(app, receiver, registry, location, token, username='github'):
    if not re.fullmatch(r'ghcr\.io/[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?', registry):
        raise ValueError('Expected a GHCR registry prefix (ghcr.io/<owner>)')
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9-]{0,38}', username):
        raise ValueError('Expected a valid registry username')
    for image, service in [(app, 'app'), (receiver, 'receiver')]:
        if not re.fullmatch(re.escape(registry) + '/flowhook-' + service + r'@sha256:[a-f0-9]{64}', image):
            raise ValueError('Expected the configured GHCR repository and an immutable digest')
    manifest = base64.b64encode((ROOT / 'infra/compose.azure.yaml').read_bytes()).decode()
    deploy = base64.b64encode((ROOT / 'scripts/deploy-azure.sh').read_bytes()).decode()
    script = f'''set -eu
: "${{REGISTRY_PASSWORD:?Missing protected registry credential}}"
cfg=$(mktemp -d)
trap 'rm -rf "$cfg" /opt/flowhook/.ci-compose.yaml /opt/flowhook/.ci-deploy.sh' EXIT
printf '%s' "$REGISTRY_PASSWORD" | docker --config "$cfg" login --username {username} --password-stdin ghcr.io >/dev/null 2>&1
unset REGISTRY_PASSWORD
printf '%s' '{manifest}' | base64 --decode > /opt/flowhook/.ci-compose.yaml
printf '%s' '{deploy}' | base64 --decode > /opt/flowhook/.ci-deploy.sh
chmod 600 /opt/flowhook/.ci-compose.yaml /opt/flowhook/.ci-deploy.sh
export DEPLOY_DIR=/opt/flowhook DOCKER_CONFIG="$cfg"
bash /opt/flowhook/.ci-deploy.sh "$APP_IMAGE" "$RECEIVER_IMAGE" /opt/flowhook/.ci-compose.yaml
'''
    return {'location': location, 'properties': {'source': {'script': script},
            'parameters': [{'name': 'APP_IMAGE', 'value': app}, {'name': 'RECEIVER_IMAGE', 'value': receiver}],
            'protectedParameters': [{'name': 'REGISTRY_PASSWORD', 'value': token}],
            'timeoutInSeconds': 600, 'asyncExecution': False, 'treatFailureAsDeploymentFailure': True}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('app')
    parser.add_argument('receiver')
    args = parser.parse_args()
    subscription = os.environ['AZURE_SUBSCRIPTION_ID']
    group = os.environ['AZURE_RESOURCE_GROUP']
    vm = os.environ['AZURE_VM_NAME']
    registry = os.environ['CONTAINER_REGISTRY']
    username = os.environ.get('REGISTRY_USERNAME', 'github')
    location = os.environ.get('AZURE_LOCATION', 'japaneast')
    if any(not re.fullmatch(r'[A-Za-z0-9_.-]+', value) for value in [subscription, group, vm, location]):
        raise ValueError('Invalid Azure deployment identifiers')
    # Validate destinations before reading any credential.
    payload(args.app, args.receiver, registry, location, '', username)
    token = os.environ['REGISTRY_TOKEN'].strip()
    if not token:
        raise ValueError('Missing REGISTRY_TOKEN')
    body = payload(args.app, args.receiver, registry, location, token, username)
    name = 'flowhook-deploy-' + uuid.uuid4().hex[:12]
    base = f'https://management.azure.com/subscriptions/{subscription}/resourceGroups/{group}/providers/Microsoft.Compute/virtualMachines/{vm}'
    resource = base + '/runCommands/' + name
    api = '?api-version=2024-11-01'

    def az(*parts):
        result = subprocess.run(['az', *parts], text=True, capture_output=True)
        if result.returncode:
            raise RuntimeError(result.stderr.replace(token, '[REDACTED]')[-1500:])
        return result.stdout

    # Temporary private request file is outside the repository and removed immediately after PUT.
    with tempfile.NamedTemporaryFile(mode='w', prefix='flowhook-run-', suffix='.json') as request:
        json.dump(body, request)
        request.flush()
        az('rest', '--method', 'put', '--url', resource + api, '--body', '@' + request.name, '--output', 'none')
    deadline = time.monotonic() + 660
    while time.monotonic() < deadline:
        raw = az('rest', '--method', 'get', '--url', resource + api + '&$expand=instanceView',
                 '--query', '{provisioning:properties.provisioningState,view:properties.instanceView}', '-o', 'json')
        state = json.loads(raw)
        view = state.get('view') or {}
        execution = view.get('executionState')
        if execution in {'Succeeded', 'Failed', 'TimedOut', 'Canceled'} or state.get('provisioning') == 'Failed':
            output = ((view.get('output') or '') + (view.get('error') or '')).replace(token, '[REDACTED]')
            print(output[-3000:])
            success = execution == 'Succeeded' and view.get('exitCode') == 0
            az('rest', '--method', 'delete', '--url', resource + api, '--output', 'none')
            if not success:
                raise RuntimeError(f'Deployment command failed: state={execution}, exit={view.get("exitCode")}')
            print('Azure deployment and readiness verification succeeded.')
            return
        time.sleep(5)
    raise RuntimeError(f'Deployment timed out; inspect managed command {name} before retrying.')


if __name__ == '__main__':
    main()

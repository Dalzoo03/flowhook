#!/usr/bin/env python3
"""Isolated, disposable kind lab. Never reads or changes the user's kubeconfig."""
import base64
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
KIND = shutil.which('kind') or str(ROOT / '.local/tools/kind')
KUBECTL = shutil.which('kubectl')


def run(args, *, check=True, data=None):
    result = subprocess.run(args, cwd=ROOT, input=data, text=True, capture_output=True)
    if check and result.returncode:
        # Secret-bearing apply input/output is intentionally not included.
        raise RuntimeError(f'Command failed: {args[0]} {args[1]} (exit {result.returncode})\n{result.stderr[-2000:]}')
    return result


def main():
    assert KUBECTL and Path(KIND).exists(), 'Install kubectl and a verified kind binary first'
    name = 'flowhook-lab-' + secrets.token_hex(4)
    with tempfile.TemporaryDirectory(prefix='flowhook-k8s-') as temp:
        kubeconfig = str(Path(temp) / 'kubeconfig')
        k = [KUBECTL, '--kubeconfig', kubeconfig]
        ns = ['-n', 'flowhook-lab']
        postgres_processes = ('for file in /proc/[0-9]*/comm; do '
                              'read -r process_name < "$file" || continue; '
                              'if [ "$process_name" = postgres ]; then '
                              'process_id=${file#/proc/}; kill -SIGNAL "${process_id%/comm}"; fi; done')
        try:
            print('Creating isolated kind cluster', name, flush=True)
            run([KIND, 'create', 'cluster', '--name', name, '--kubeconfig', kubeconfig,
                 '--config', 'experiments/kubernetes/kind.yaml', '--wait', '180s'])
            # Docker Desktop's multi-platform index may include unloaded architectures.
            platform = run(['docker', 'version', '--format', '{{.Server.Os}}/{{.Server.Arch}}']).stdout.strip()
            archive = str(Path(temp) / 'images.tar')
            run(['docker', 'image', 'save', '--platform', platform, '--output', archive,
                 'flowhook-app:lab', 'flowhook-receiver:lab', 'postgres:17-bookworm'])
            run([KIND, 'load', 'image-archive', '--name', name, archive])
            run(k + ['create', 'namespace', 'flowhook-lab'])
            secret = {'apiVersion': 'v1', 'kind': 'Secret',
                      'metadata': {'name': 'lab-secrets', 'namespace': 'flowhook-lab'},
                      'stringData': {'db-password': secrets.token_urlsafe(32),
                                     'admin-password': secrets.token_urlsafe(32),
                                     'signing-key': base64.b64encode(os.urandom(32)).decode()}}
            run(k + ['apply', '-f', '-'], data=json.dumps(secret))
            run(k + ['apply', '-f', 'experiments/kubernetes/lab.yaml'])
            for deployment in ['postgres', 'receiver', 'app']:
                run(k + ns + ['rollout', 'status', 'deployment/' + deployment, '--timeout=300s'])
            ready = json.loads(run(k + ns + ['get', 'deployment', 'app', '-o', 'json']).stdout)
            assert ready['status']['readyReplicas'] == 2
            print('PASS: PostgreSQL, receiver and two app replicas ready; configured probes passed', flush=True)
            pods = json.loads(run(k + ns + ['get', 'pods', '-l', 'app=app', '-o', 'json']).stdout)['items']
            # A DB outage should remove traffic, without restarting healthy app processes.
            with socket.socket() as sock:
                sock.bind(('127.0.0.1', 0))
                port = sock.getsockname()[1]
            forward = subprocess.Popen(k + ns + ['port-forward', '--address', '127.0.0.1',
                                       'pod/' + pods[0]['metadata']['name'], f'{port}:8080'],
                                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            try:
                origin = f'http://127.0.0.1:{port}/actuator/health/'
                for _ in range(30):
                    try:
                        with urllib.request.urlopen(origin + 'liveness', timeout=3) as response:
                            assert response.status == 200
                        break
                    except OSError:
                        time.sleep(1)
                else:
                    raise AssertionError('App port-forward did not become available')
                before = {pod['metadata']['uid']: pod['status']['containerStatuses'][0]['restartCount'] for pod in pods}
                run(k + ns + ['exec', 'deployment/postgres', '--', '/bin/sh', '-c', postgres_processes.replace('SIGNAL', 'STOP')])
                run(k + ns + ['wait', '--for=condition=Ready=false', 'pod', '-l', 'app=app', '--timeout=90s'])
                try:
                    urllib.request.urlopen(origin + 'readiness', timeout=10)
                    raise AssertionError('Readiness must fail when DB is unavailable')
                except urllib.error.HTTPError as failure:
                    assert failure.code == 503
                with urllib.request.urlopen(origin + 'liveness', timeout=5) as response:
                    assert response.status == 200
                after = json.loads(run(k + ns + ['get', 'pods', '-l', 'app=app', '-o', 'json']).stdout)['items']
                assert all(before[pod['metadata']['uid']] == pod['status']['containerStatuses'][0]['restartCount'] for pod in after)
                print('PASS: DB outage made readiness503 and Pods unready; liveness200 and no app restarts', flush=True)
            finally:
                forward.terminate()
                forward.wait(timeout=10)
                run(k + ns + ['exec', 'deployment/postgres', '--', '/bin/sh', '-c', postgres_processes.replace('SIGNAL', 'CONT')])
            run(k + ns + ['rollout', 'status', 'deployment/postgres', '--timeout=180s'])
            run(k + ns + ['rollout', 'status', 'deployment/app', '--timeout=180s'])
            print('PASS: DB recovery restored app readiness', flush=True)
            removed = pods[0]['metadata']['uid']
            run(k + ns + ['delete', 'pod', pods[0]['metadata']['name'], '--wait=true'])
            run(k + ns + ['rollout', 'status', 'deployment/app', '--timeout=180s'])
            pods = json.loads(run(k + ns + ['get', 'pods', '-l', 'app=app', '-o', 'json']).stdout)['items']
            assert len(pods) == 2 and removed not in [p['metadata']['uid'] for p in pods]
            print('PASS: deleting one app Pod restored two ready replicas with a new UID', flush=True)
            run(k + ns + ['set', 'image', 'deployment/app', 'app=flowhook-app:deliberately-missing'])
            failed = run(k + ns + ['rollout', 'status', 'deployment/app', '--timeout=20s'], check=False)
            assert failed.returncode != 0, 'Missing image should not roll out successfully'
            run(k + ns + ['rollout', 'undo', 'deployment/app'])
            run(k + ns + ['rollout', 'status', 'deployment/app', '--timeout=180s'])
            current = json.loads(run(k + ns + ['get', 'deployment', 'app', '-o', 'json']).stdout)
            assert current['spec']['template']['spec']['containers'][0]['image'] == 'flowhook-app:lab'
            assert current['status']['readyReplicas'] == 2
            print('PASS: bad image rollout failed, rollback restored the original image and two ready replicas', flush=True)
        finally:
            run([KIND, 'delete', 'cluster', '--name', name, '--kubeconfig', kubeconfig])
            print('Removed only this lab cluster', name, flush=True)


if __name__ == '__main__':
    main()

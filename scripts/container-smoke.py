#!/usr/bin/env python3
"""Build and exercise a disposable Compose project, without reading the user's .env."""
import http.cookiejar
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parents[1]


def free_port():
    with socket.socket() as connection:
        connection.bind(('127.0.0.1', 0))
        return connection.getsockname()[1]


def main():
    name = 'flowhook-smoke-' + secrets.token_hex(4)
    report_directory = ROOT / 'docs/experiments' / name
    report_directory.mkdir(exist_ok=False)
    environment = dict(os.environ, POSTGRES_PASSWORD=secrets.token_urlsafe(32),
                       FLOWHOOK_ADMIN_PASSWORD=secrets.token_urlsafe(32),
                       APP_PORT=str(free_port()), POSTGRES_PORT=str(free_port()))
    compose = ['docker', 'compose', '--env-file', '/dev/null', '--project-name', name, '--profile', 'app']

    def dc(*args):
        result = subprocess.run(compose + list(args), cwd=ROOT, env=environment, text=True, capture_output=True)
        if result.returncode:
            raise RuntimeError(f'Compose {args[0]} failed (exit {result.returncode})\n{result.stderr[-2000:]}')
        return result.stdout.strip()

    client = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    origin = 'http://127.0.0.1:' + environment['APP_PORT']

    def request(path, body=None, headers=None, form=False):
        headers = dict(headers or {})
        if body is not None:
            headers['Content-Type'] = 'application/x-www-form-urlencoded' if form else 'application/json'
            body = urllib.parse.urlencode(body).encode() if form else json.dumps(body).encode()
        with client.open(urllib.request.Request(origin + path, body, headers), timeout=10) as response:
            data = response.read()
            return response.status, json.loads(data) if data else None

    try:
        print('Building and starting isolated Compose project', name, flush=True)
        dc('up', '--detach', '--build')
        for _ in range(120):
            if dc('ps', '--all', '--format', '{{.State}}', 'app') == 'exited':
                raise AssertionError('App container exited before readiness; inspect its startup error')
            try:
                status, health = request('/actuator/health/readiness')
                if status == 200 and health['status'] == 'UP':
                    break
            except (OSError, urllib.error.HTTPError):
                pass
            time.sleep(2)
        else:
            raise AssertionError('App readiness did not become UP')
        assert dc('port', 'app', '8080').startswith('127.0.0.1:')
        assert dc('port', 'postgres', '5432').startswith('127.0.0.1:')
        assert dc('exec', '-T', 'app', 'id', '-u') == '10001'
        assert dc('exec', '-T', 'receiver', 'id', '-u') == '10001'
        assert dc('exec', '-T', 'app', 'stat', '-c', '%a:%u', '/app/.local/webhook-signing.key') == '600:10001'
        for service, destination in [('app','/app/protection'),('receiver','/app/receiver-keys')]:
            container_id=dc('ps','--quiet',service)
            mounts=json.loads(subprocess.check_output(['docker','inspect','--format','{{json .Mounts}}',container_id],text=True))
            assert any(m['Destination']==destination and m['RW'] is False for m in mounts)
            forbidden='/app/receiver-keys' if service=='app' else '/app/protection'
            assert not any(m['Destination']==forbidden for m in mounts)
            assert subprocess.check_output(['docker','inspect','--format','{{ index .Config.Labels "dev.flowhook.signing-keys" }}',container_id],text=True).strip()=='1'
        print('PASS: protection and receiver keys use separate read-only mounts; compatibility labels present',flush=True)
        print('PASS: app readiness UP, app/receiver UID10001, shared signing key mode600', flush=True)
        _, csrf = request('/api/auth/csrf')
        request('/api/auth/login', {'username': 'admin', 'password': environment['FLOWHOOK_ADMIN_PASSWORD']},
                {csrf['headerName']: csrf['token']}, form=True)
        _, csrf = request('/api/auth/csrf')
        headers = {csrf['headerName']: csrf['token']}
        status, project = request('/api/projects', {'name': 'container-smoke'}, headers)
        assert status == 201
        prefix = '/api/projects/' + str(project['id'])
        request(prefix + '/endpoints', {'name': 'receiver', 'url': 'http://receiver:9090/webhooks', 'eventType': 'smoke.created'}, headers)
        status, key = request(prefix + '/api-keys', {'name': 'container-smoke'}, headers)
        assert status == 201 and key['key']
        status, _ = request('/v1/events', {'eventId': 'container-smoke', 'type': 'smoke.created', 'data': {'synthetic': True}},
                            {'Authorization': 'Bearer ' + key['key']})
        assert status == 202
        for _ in range(45):
            _, page = request(prefix + '/deliveries')
            if page['content'] and page['content'][0]['status'] == 'SUCCEEDED':
                break
            time.sleep(1)
        else:
            raise AssertionError('Signed worker delivery did not succeed')
        count = dc('exec', '-T', 'postgres', 'psql', '-U', 'flowhook', '-d', 'flowhook', '-Atc',
                   'SELECT count(*) FROM demo_receiver.business_effects')
        assert count == '1', 'Expected exactly one receiver business effect'
        print('PASS: session+CSRF login, project/API key, event ingestion, signed worker delivery and one receiver business effect', flush=True)
        load_environment = dict(environment, LOAD_BASE_URL=origin,
                                LOAD_ADMIN_PASSWORD=environment['FLOWHOOK_ADMIN_PASSWORD'],
                                LOAD_RECEIVER_URL='http://receiver:9090/webhooks')
        subprocess.run(['python3', 'scripts/load-check.py', '--allow-isolated-load', '--events', '25',
                        '--wait-seconds', '90', '--report', str(report_directory / 'load.json')],
                       cwd=ROOT, env=load_environment, check=True)
        dc('down', '--volumes', '--remove-orphans')
        environment['FLOWHOOK_ADMIN_PASSWORD'] = ''
        dc('up', '--detach', '--no-build')
        for _ in range(90):
            if dc('ps', '--all', '--format', '{{.State}}', 'app') == 'exited':
                raise AssertionError('File-password app exited before readiness')
            try:
                status, health = request('/actuator/health/readiness')
                if status == 200 and health['status'] == 'UP':
                    break
            except (OSError, urllib.error.HTTPError):
                pass
            time.sleep(2)
        else:
            raise AssertionError('File-password bootstrap did not become ready')
        assert dc('exec', '-T', 'app', 'stat', '-c', '%a:%u', '/app/.local/admin-password') == '600:10001'
        assert dc('exec', '-T', 'postgres', 'psql', '-U', 'flowhook', '-d', 'flowhook', '-Atc',
                  "SELECT enabled FROM public.app_users WHERE username='admin'") == 't'
        print('PASS: empty password env bootstrapped enabled admin with private UID10001 password file; no file contents read', flush=True)


    finally:
        dc('down', '--volumes', '--remove-orphans', '--rmi', 'local')
        print('Removed only this smoke project and its disposable volumes', name, flush=True)


if __name__ == '__main__':
    main()

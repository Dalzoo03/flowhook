#!/usr/bin/env python3
"""SC-004: kill the app mid-way through 100 deliveries in a disposable Compose project and verify full recovery.

Never reads the user's .env; uses a random project name, ports and passwords; removes containers and volumes."""
import http.cookiejar, json, os, secrets, socket, subprocess, time, urllib.error, urllib.parse, urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'docs/experiments/sc004-crash-100/summary.json'
STATUSES = ['PENDING', 'PROCESSING', 'RETRY_WAIT', 'SUCCEEDED', 'DEAD']


def free_port():
    with socket.socket() as s:
        s.bind(('127.0.0.1', 0)); return s.getsockname()[1]


def main():
    name = 'flowhook-sc004-' + secrets.token_hex(4)
    env = dict(os.environ, POSTGRES_PASSWORD=secrets.token_urlsafe(32), FLOWHOOK_ADMIN_PASSWORD=secrets.token_urlsafe(32),
               APP_PORT=str(free_port()), POSTGRES_PORT=str(free_port()))
    compose = ['docker', 'compose', '--env-file', '/dev/null', '--project-name', name, '--profile', 'app']
    summary = {'experiment': 'SC-004 crash during 100 deliveries', 'project': name,
               'startedAt': datetime.now(timezone.utc).isoformat(), 'passed': False}
    t0 = time.monotonic()

    def dc(*args):
        r = subprocess.run(compose + list(args), cwd=ROOT, env=env, text=True, capture_output=True)
        if r.returncode:
            raise RuntimeError(f'Compose {args[0]} failed (exit {r.returncode})\n{r.stderr[-2000:]}')
        return r.stdout.strip()

    def sql(query):
        return dc('exec', '-T', 'postgres', 'psql', '-U', 'flowhook', '-d', 'flowhook', '-Atc', query)

    def counts():
        rows = dict(line.split('|') for line in sql('SELECT status,count(*) FROM public.deliveries GROUP BY status').splitlines() if line)
        return {s: int(rows.get(s, 0)) for s in STATUSES}

    client = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    origin = 'http://127.0.0.1:' + env['APP_PORT']

    def request(path, body=None, headers=None, form=False):
        headers = dict(headers or {})
        if body is not None:
            headers['Content-Type'] = 'application/x-www-form-urlencoded' if form else 'application/json'
            body = urllib.parse.urlencode(body).encode() if form else json.dumps(body).encode()
        with client.open(urllib.request.Request(origin + path, body, headers), timeout=10) as r:
            data = r.read(); return r.status, json.loads(data) if data else None

    def wait_ready(label):
        start = time.monotonic()
        for _ in range(120):
            if dc('ps', '--all', '--format', '{{.State}}', 'app') == 'exited':
                raise AssertionError(label + ': app exited before readiness')
            try:
                status, health = request('/actuator/health/readiness')
                if status == 200 and health['status'] == 'UP':
                    return round(time.monotonic() - start, 1)
            except (OSError, urllib.error.HTTPError):
                pass
            time.sleep(1)
        raise AssertionError(label + ': readiness did not become UP')

    try:
        print('Starting isolated Compose project', name, flush=True)
        dc('up', '--detach', '--build')
        summary['initialReadySeconds'] = wait_ready('initial')
        _, csrf = request('/api/auth/csrf')
        request('/api/auth/login', {'username': 'admin', 'password': env['FLOWHOOK_ADMIN_PASSWORD']}, {csrf['headerName']: csrf['token']}, form=True)
        _, csrf = request('/api/auth/csrf'); h = {csrf['headerName']: csrf['token']}
        _, project = request('/api/projects', {'name': 'sc004'}, h)
        prefix = '/api/projects/' + str(project['id'])
        status, endpoint = request(prefix + '/endpoints', {'name': 'receiver', 'url': 'http://receiver:9090/webhooks', 'eventType': 'crash.created'}, h)
        assert status == 201 and endpoint.get('active', True), 'endpoint must be active'
        _, key = request(prefix + '/api-keys', {'name': 'sc004'}, h)
        auth = {'Authorization': 'Bearer ' + key['key']}
        event_ids = [f'sc004-{i:03d}' for i in range(100)]
        for eid in event_ids:
            status, _ = request('/v1/events', {'eventId': eid, 'type': 'crash.created', 'data': {'n': eid}}, auth)
            assert status == 202, (eid, status)
        summary['acceptedEvents'] = len(event_ids)
        # Kill as soon as delivery is visibly in progress (some, but not all, SUCCEEDED).
        before = counts()
        for _ in range(200):
            if before['SUCCEEDED'] >= 1: break
            before = counts()
        summary['countsBeforeKill'] = before
        cid = dc('ps', '--quiet', 'app')
        subprocess.run(['docker', 'kill', '-s', 'KILL', cid], check=True, capture_output=True)
        killed_at = time.monotonic()
        summary['killedAtSeconds'] = round(killed_at - t0, 1)
        snapshot = counts()
        summary['snapshotAfterKill'] = snapshot
        summary['midFlightKill'] = 1 <= snapshot['SUCCEEDED'] < 100
        print('Snapshot after kill', snapshot, flush=True)
        dc('up', '--detach', '--no-build', 'app')
        summary['restartReadySeconds'] = wait_ready('restart')
        final = None
        for _ in range(180):
            final = counts()
            if final['SUCCEEDED'] == 100: break
            time.sleep(1)
        summary['recoverySecondsAfterKill'] = round(time.monotonic() - killed_at, 1)
        summary['finalCounts'] = final
        rows = sql("SELECT d.id||'|'||e.event_id||'|'||d.status FROM public.deliveries d JOIN public.events e ON e.id=d.event_id ORDER BY d.id").splitlines()
        ids = [r.split('|')[0] for r in rows]; events = [r.split('|')[1] for r in rows]
        receipts = dict(l.split('|') for l in sql('SELECT delivery_id,receipt_count FROM demo_receiver.receipts').splitlines() if l)
        effects = sql('SELECT delivery_id FROM demo_receiver.business_effects').splitlines()
        checks = {
            'deliveriesExactly100': len(rows) == 100,
            'allSucceeded': all(r.endswith('|SUCCEEDED') for r in rows),
            'eventIdsOneToOne': sorted(events) == event_ids and len(set(ids)) == 100,
            'receiverUniqueDeliveries100': set(receipts) == set(ids),
            'businessEffects100NoDuplicates': len(effects) == 100 and set(effects) == set(ids),
            'midFlightKill': summary['midFlightKill'],
        }
        summary['receiverRedeliveredCount'] = sum(1 for v in receipts.values() if int(v) > 1)
        summary['receiverTotalReceipts'] = sum(int(v) for v in receipts.values())
        summary['attemptOutcomes'] = dict(l.split('|') for l in sql("SELECT coalesce(outcome,'NULL'),count(*) FROM public.delivery_attempts GROUP BY 1").splitlines() if l)
        summary['checks'] = checks
        summary['passed'] = all(checks.values())
        print(json.dumps(checks), flush=True)
        if not summary['passed']:
            raise AssertionError('SC-004 checks failed')
    except Exception as e:
        summary['error'] = f'{type(e).__name__}: {str(e)[:500]}'
        raise
    finally:
        summary['totalSeconds'] = round(time.monotonic() - t0, 1)
        try:
            dc('down', '--volumes', '--remove-orphans')
            summary['cleanup'] = 'compose down --volumes --remove-orphans succeeded'
        except Exception as e:
            summary['cleanup'] = 'FAILED: ' + str(e)[:300]
        OUT.parent.mkdir(parents=True, exist_ok=True)
        OUT.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + '\n')
        print('Wrote', OUT.relative_to(ROOT), 'cleanup:', summary['cleanup'], flush=True)


if __name__ == '__main__':
    main()

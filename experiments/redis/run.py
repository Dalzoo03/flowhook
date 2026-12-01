#!/usr/bin/env python3
"""Two separate worker processes, one disposable Redis; no third-party Python packages."""
import concurrent.futures
import datetime
import json
import multiprocessing
import os
from pathlib import Path
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parents[2]
IMAGE = "redis:7.4.2-alpine"
LIMIT = 10
REQUESTS = 12
LUA = """local n = redis.call('INCR', KEYS[1])
if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
if n <= tonumber(ARGV[2]) then return 1 else return 0 end"""


def initialize_worker(barrier):
    global START
    START = barrier


def docker(*args, timeout=15):
    return subprocess.check_output(["docker", *args], text=True, stderr=subprocess.PIPE,
                                   timeout=timeout).strip()


def worker(mode, container):
    START.wait(timeout=20)
    accepted = deferred = 0
    for _ in range(REQUESTS if mode != "outage" else 2):
        if mode == "memory":
            accepted += int(accepted < LIMIT)
        else:
            try:
                accepted += int(docker("exec", container, "redis-cli", "--raw", "EVAL",
                                       LUA, "1", "lab:window", "30000", str(LIMIT)))
            except (subprocess.SubprocessError, ValueError):
                # Redis unavailable: defer the delivery; never bypass the shared limit.
                deferred += 1
    return {"pid": os.getpid(), "accepted": accepted, "deferred": deferred}


def workers(mode, container):
    with concurrent.futures.ProcessPoolExecutor(max_workers=2, initializer=initialize_worker,
                                                initargs=(multiprocessing.Barrier(2),)) as pool:
        futures = [pool.submit(worker, mode, container) for _ in range(2)]
        rows = [future.result(timeout=120) for future in futures]
    assert len({row["pid"] for row in rows}) == 2, rows
    return rows


def main():
    container = "flowhook-redis-lab-" + uuid.uuid4().hex[:12]
    created = False
    try:
        docker("run", "-d", "--name", container, "--memory", "128m", IMAGE,
               "redis-server", "--save", "", "--appendonly", "no", timeout=180)
        created = True
        for _ in range(30):
            try:
                if docker("exec", container, "redis-cli", "ping") == "PONG":
                    break
            except subprocess.SubprocessError:
                pass
            time.sleep(0.2)
        else:
            raise RuntimeError("Redis readiness timed out")
        memory = workers("memory", container)
        shared = workers("shared", container)
        ttl = int(docker("exec", container, "redis-cli", "PTTL", "lab:window"))
        counter = int(docker("exec", container, "redis-cli", "GET", "lab:window"))
        assert sum(row["accepted"] for row in memory) == 2 * LIMIT, memory
        assert sum(row["accepted"] for row in shared) == LIMIT, shared
        assert 0 < ttl <= 30000 and counter == 2 * REQUESTS, (ttl, counter)
        assert docker("exec", container, "redis-cli", "--raw", "EVAL", LUA, "1",
                      "lab:expiry", "200", "1") == "1"
        time.sleep(0.4)
        expired = int(docker("exec", container, "redis-cli", "EXISTS", "lab:expiry")) == 0
        assert expired
        info = docker("exec", container, "redis-cli", "INFO", "server")
        version = next(line.split(":", 1)[1] for line in info.splitlines()
                       if line.startswith("redis_version:"))
        digest = docker("image", "inspect", IMAGE, "--format", "{{index .RepoDigests 0}}")
        docker("stop", "-t", "2", container)
        outage = workers("outage", container)
        assert sum(row["accepted"] for row in outage) == 0
        assert sum(row["deferred"] for row in outage) == 4
        report = {"recordedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
                  "image": IMAGE, "imageDigest": digest, "redisVersion": version,
                  "workers": 2, "requestsPerWorker": REQUESTS, "limit": LIMIT,
                  "windowMillis": 30000, "memory": memory, "shared": shared,
                  "sharedCounter": counter, "ttlAfterRequestsMillis": ttl,
                  "expiryObserved": expired, "outage": outage,
                  "failurePolicy": "defer, no fail-open", "assertions": "PASS"}
        path = ROOT / "docs/experiments/redis-observed.json"
        path.write_text(json.dumps(report, indent=2) + "\n")
        print(json.dumps(report, indent=2))
    finally:
        if created:
            docker("rm", "-f", "-v", container)


if __name__ == "__main__":
    main()

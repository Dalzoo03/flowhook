#!/usr/bin/env python3
"""Bounded synthetic load against an explicitly approved isolated loopback app."""
import argparse
import base64
import collections
import datetime
import http.cookiejar
import json
import math
import os
from pathlib import Path
import sys
import time
import threading
import urllib.error
import urllib.parse
import urllib.request
import uuid


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, response, code, message, headers, url):
        return None


def percentile(values, percent):
    return sorted(values)[max(0, math.ceil(len(values) * percent) - 1)] if values else None


def receiver_target_allowed(url):
    try:
        target = urllib.parse.urlsplit(url)
        allowed = (target.hostname == "127.0.0.1" and target.port) or (target.hostname == "receiver" and target.port == 9090)
        return bool(target.scheme == "http" and allowed and target.path == "/webhooks" and target.query in {"", "mode=delay"} and not target.fragment and target.username is None)
    except ValueError:
        return False


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--allow-isolated-load", action="store_true", required=True)
    parser.add_argument("--events", type=int, default=25)
    parser.add_argument("--wait-seconds", type=int, default=90)
    parser.add_argument("--report", default="docs/experiments/load-observed.json")
    args = parser.parse_args()
    if not 1 <= args.events <= 100 or not 1 <= args.wait_seconds <= 180:
        parser.error("events must be 1..100 and wait-seconds 1..180")
    base = os.environ.get("LOAD_BASE_URL", "").rstrip("/")
    parsed = urllib.parse.urlsplit(base)
    if parsed.scheme != "http" or parsed.hostname not in {"127.0.0.1", "localhost"} or not parsed.port or parsed.path or parsed.query or parsed.fragment or parsed.username:
        parser.error("LOAD_BASE_URL must be an explicit loopback http origin with port")
    metric_bases = os.environ.get("LOAD_METRIC_BASE_URLS", base).split(",")
    for origin in metric_bases:
        metric_origin = urllib.parse.urlsplit(origin)
        if metric_origin.scheme != "http" or metric_origin.hostname not in {"127.0.0.1", "localhost"} or not metric_origin.port or metric_origin.path or metric_origin.query or metric_origin.fragment or metric_origin.username:
            parser.error("LOAD_METRIC_BASE_URLS must contain explicit loopback HTTP origins")
    password = os.environ.get("LOAD_ADMIN_PASSWORD")
    if not password:
        parser.error("LOAD_ADMIN_PASSWORD is required for the explicitly isolated app")
    receiver = os.environ.get("LOAD_RECEIVER_URL", "http://127.0.0.1:9090/webhooks")
    if not receiver_target_allowed(receiver):
        parser.error("LOAD_RECEIVER_URL must be an isolated receiver /webhooks with no query or mode=delay")
    cookies = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cookies),
                                        urllib.request.ProxyHandler({}), NoRedirect())
    observer_client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cookies), urllib.request.ProxyHandler({}), NoRedirect())
    csrf = {}

    def request(method, path, body=None, api_key=None, form=False, monitoring=False, metric_base=None, client=None):
        headers = {}
        if monitoring:
            headers["Authorization"] = "Basic " + base64.b64encode(("admin:" + password).encode()).decode()
        elif api_key:
            headers["Authorization"] = "Bearer " + api_key
        elif method not in {"GET", "HEAD"}:
            headers[csrf["headerName"]] = csrf["token"]
        if form:
            data = urllib.parse.urlencode(body).encode()
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        else:
            data = None if body is None else json.dumps(body).encode()
            if data is not None:
                headers["Content-Type"] = "application/json"
        started = time.perf_counter()
        try:
            with (client or opener).open(urllib.request.Request((metric_base or base) + path, data=data, headers=headers, method=method), timeout=10) as response:
                raw = response.read(1024 * 1024)
                return response.status, json.loads(raw) if raw else None, (time.perf_counter() - started) * 1000
        except urllib.error.HTTPError as failure:
            raise RuntimeError(f"HTTP {failure.code} at {method} {path}") from None

    csrf = request("GET", "/api/auth/csrf")[1]
    request("POST", "/api/auth/login", {"username": "admin", "password": password}, form=True)
    csrf = request("GET", "/api/auth/csrf")[1]
    suffix = uuid.uuid4().hex[:12]
    project = request("POST", "/api/projects", {"name": "load-" + suffix})[1]["id"]
    path = f"/api/projects/{project}"
    key = endpoint = None
    statuses = collections.Counter()
    latencies = []
    completion = []
    submitted = {}
    state_counts = {}
    cleanup = {}
    error = None
    metric_delta = None
    observation_lock = threading.Lock()
    stop_observer = threading.Event()
    observation_done = threading.Event()
    terminal = set()
    poll_errors = []
    observer = None

    def observe_completions():
        nonlocal state_counts
        try:
            while not stop_observer.is_set():
                rows = []
                for page in range(math.ceil(args.events / 100)):
                    rows.extend(request("GET", path + f"/deliveries?page={page}&size=100", client=observer_client)[1]["content"])
                with observation_lock:
                    state_counts = dict(collections.Counter(row["status"] for row in rows))
                    for row in rows:
                        began = submitted.get(row["eventId"])
                        if began is not None and row["status"] in {"SUCCEEDED", "DEAD"} and row["eventId"] not in terminal:
                            terminal.add(row["eventId"])
                            completion.append((time.perf_counter() - began) * 1000)
                    if len(terminal) == args.events:
                        observation_done.set()
                        return
                stop_observer.wait(0.5)
        except Exception as failure:
            poll_errors.append(str(failure) if isinstance(failure, RuntimeError) else type(failure).__name__)
            observation_done.set()

    started = time.perf_counter()
    try:
        metric_path = "/actuator/metrics/flowhook.delivery.attempts?tag=outcome:SUCCESS"
        metric_before = sum(request("GET", metric_path, monitoring=True, metric_base=origin)[1]["measurements"][0]["value"] for origin in metric_bases)
        endpoint = request("POST", path + "/endpoints", {"name": "synthetic-load", "url": receiver, "eventType": "load.synthetic"})[1]
        key = request("POST", path + "/api-keys", {"name": "synthetic-load"})[1]
        observer = threading.Thread(target=observe_completions, daemon=True)
        observer.start()
        for index in range(args.events):
            event_id = f"load-{suffix}-{index}"
            began = time.perf_counter()
            status, receipt, elapsed = request("POST", "/v1/events", {
                "eventId": event_id, "type": "load.synthetic", "data": {"synthetic": True, "sequence": index}}, api_key=key["key"])
            statuses[str(status)] += 1
            latencies.append(elapsed)
            if status != 202 or receipt["matchedDeliveryCount"] != 1:
                raise RuntimeError("Expected one new delivery per synthetic event")
            with observation_lock:
                submitted[receipt["id"]] = began
        deadline = time.monotonic() + args.wait_seconds
        while time.monotonic() < deadline and not observation_done.wait(0.1):
            pass
        if poll_errors:
            raise RuntimeError("Completion polling failed: " + poll_errors[0])
        if state_counts.get("SUCCEEDED", 0) != args.events:
            raise RuntimeError("Synthetic deliveries did not all succeed before deadline")
        metric_after = sum(request("GET", metric_path, monitoring=True, metric_base=origin)[1]["measurements"][0]["value"] for origin in metric_bases)
        metric_delta = metric_after - metric_before
        if metric_delta < args.events:
            raise RuntimeError("Observed success counter did not cover synthetic deliveries")
    except Exception as failure:
        error = str(failure) if isinstance(failure, RuntimeError) else type(failure).__name__
    finally:
        stop_observer.set()
        if observer:
            observer.join(timeout=12)
            if observer.is_alive():
                error = "Completion observer did not stop"
        if endpoint:
            try:
                request("PATCH", path + f"/endpoints/{endpoint['id']}", {
                    "name": "synthetic-load", "url": receiver, "eventType": "load.synthetic", "active": False})
                cleanup["endpointDisabled"] = True
            except Exception:
                cleanup["endpointDisabled"] = False
        if key:
            try:
                request("DELETE", path + f"/api-keys/{key['id']}")
                cleanup["apiKeyRevoked"] = True
            except Exception:
                cleanup["apiKeyRevoked"] = False
    report = {
        "recordedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
        "scenario": "sequential synthetic ingestion, one endpoint, existing worker, loopback app with isolated receiver",
        "concurrency": 1, "metricInstances": len(metric_bases), "projectId": project, "requestedEvents": args.events,
        "ingestionHttpCounts": dict(statuses), "deliveryStatusCounts": state_counts,
        "observedSuccessCounterDelta": metric_delta,
        "ingestionLatencyMs": {"samples": len(latencies), "p50": percentile(latencies, 0.5), "p95": percentile(latencies, 0.95)},
        "observedCompletionLatencyMs": {"samples": len(completion), "p50": percentile(completion, 0.5), "p95": percentile(completion, 0.95)},
        "elapsedSeconds": time.perf_counter() - started, "pollIntervalSeconds": 0.5,
        "completionObservation": "concurrent polling during submission and drain",
        "cleanup": cleanup, "assertions": "PASS" if error is None and all(cleanup.values()) else "FAIL",
        "error": error,
        "limits": "small sequential smoke; completion includes poll delay; no capacity or production percentile claim",
    }
    destination = Path(args.report).resolve()
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps(report, indent=2))
    return 0 if report["assertions"] == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())

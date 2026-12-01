#!/usr/bin/env python3
"""Start only disposable lab containers, run Java assertions, remove own resources."""
import datetime
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parents[2]
KAFKA_IMAGE = "apache/kafka:4.1.0"
POSTGRES_IMAGE = "postgres:17.5-alpine"


def run(*command, timeout=30, env=None):
    try:
        return subprocess.check_output(command, text=True, stderr=subprocess.PIPE,
                                       timeout=timeout, env=env).strip()
    except subprocess.TimeoutExpired:
        raise RuntimeError(f"{command[0]} {command[1]} timed out after {timeout}s") from None
    except subprocess.CalledProcessError as failure:
        raise RuntimeError(f"{command[0]} {command[1]} failed: {failure.stderr[-2000:]}") from None


def free_port():
    with socket.socket() as candidate:
        candidate.bind(("127.0.0.1", 0))
        return candidate.getsockname()[1]


def ready(command, seconds):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            run(*command, timeout=10)
            return
        except RuntimeError:
            time.sleep(1)
    raise RuntimeError("Lab service readiness deadline exceeded")


def main():
    suffix = uuid.uuid4().hex[:12]
    broker = "flowhook-kafka-lab-" + suffix
    postgres = "flowhook-outbox-lab-" + suffix
    created = []
    kafka_port, pg_port = free_port(), free_port()
    password = secrets.token_hex(24)
    try:
        for image in (POSTGRES_IMAGE, KAFKA_IMAGE):
            run("docker", "pull", image, timeout=600)
        created.append(postgres)
        run("docker", "run", "-d", "--name", postgres, "--memory", "256m",
            "-p", f"127.0.0.1:{pg_port}:5432", "-e", "POSTGRES_USER=lab",
            "-e", "POSTGRES_DB=lab", "-e", "POSTGRES_PASSWORD",
            POSTGRES_IMAGE, env={**os.environ, "POSTGRES_PASSWORD": password})
        broker_env = {
            "KAFKA_NODE_ID": "1", "KAFKA_PROCESS_ROLES": "broker,controller",
            "KAFKA_LISTENERS": "PLAINTEXT://:9092,CONTROLLER://:9093",
            "KAFKA_ADVERTISED_LISTENERS": f"PLAINTEXT://127.0.0.1:{kafka_port}",
            "KAFKA_LISTENER_SECURITY_PROTOCOL_MAP": "CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT",
            "KAFKA_CONTROLLER_LISTENER_NAMES": "CONTROLLER",
            "KAFKA_INTER_BROKER_LISTENER_NAME": "PLAINTEXT",
            "KAFKA_CONTROLLER_QUORUM_VOTERS": "1@localhost:9093",
            "KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR": "1",
            "KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR": "1",
            "KAFKA_TRANSACTION_STATE_LOG_MIN_ISR": "1",
            "KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS": "0",
            "KAFKA_HEAP_OPTS": "-Xms256m -Xmx512m",
        }
        command = ["docker", "run", "-d", "--name", broker, "--memory", "1g",
                   "-p", f"127.0.0.1:{kafka_port}:9092"]
        for key, value in broker_env.items():
            command.extend(["-e", key + "=" + value])
        command.append(KAFKA_IMAGE)
        created.append(broker)
        run(*command)
        ready(["docker", "exec", postgres, "pg_isready", "-U", "lab", "-d", "lab"], 60)
        # A TCP-ready local listener suffices; Admin.createTopics below verifies Kafka protocol readiness.
        deadline = time.monotonic() + 90
        while True:
            try:
                with socket.create_connection(("127.0.0.1", kafka_port), timeout=1):
                    break
            except OSError:
                if time.monotonic() >= deadline:
                    raise RuntimeError("Kafka listener readiness deadline exceeded")
                time.sleep(1)
        environment = dict(os.environ)
        environment.update({
            "KAFKA_LAB_BOOTSTRAP": f"127.0.0.1:{kafka_port}",
            "KAFKA_LAB_JDBC_URL": f"jdbc:postgresql://127.0.0.1:{pg_port}/lab?connectTimeout=5&socketTimeout=10",
            "KAFKA_LAB_JDBC_PASSWORD": password,
            "KAFKA_LAB_REPORT_PATH": str(ROOT / "docs/experiments/kafka-observed.json"),
        })
        result = subprocess.run([str(ROOT / "scripts/backend.sh"), "kafkaExperiment"],
                                cwd=ROOT, env=environment, timeout=300)
        result.check_returncode()
        versions = {
            "recordedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
            "kafkaImage": KAFKA_IMAGE,
            "kafkaBrokerVersion": run("docker", "exec", broker, "/opt/kafka/bin/kafka-topics.sh", "--version"),
            "postgresImage": POSTGRES_IMAGE,
            "imageDigests": {image: run("docker", "image", "inspect", image, "--format", "{{index .RepoDigests 0}}")
                             for image in (KAFKA_IMAGE, POSTGRES_IMAGE)},
            "topology": "single broker/controller, one partition, replication factor 1, isolated PostgreSQL",
            "memoryLimits": {"kafka": "1GiB (heap512MiB)", "postgres": "256MiB"},
        }
        (ROOT / "docs/experiments/kafka-environment.json").write_text(json.dumps(versions, indent=2) + "\n")
        print("Kafka/outbox assertions PASS; observed reports written.")
    finally:
        for container in reversed(created):
            result = subprocess.run(["docker", "rm", "-f", "-v", container],
                                    capture_output=True, text=True, timeout=30)
            if result.returncode and "No such container" not in result.stderr:
                raise RuntimeError("Could not remove own lab container: " + container)


if __name__ == "__main__":
    main()

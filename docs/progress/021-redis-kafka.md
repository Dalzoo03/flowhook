# 021 — 격리 Redis·Kafka/outbox 학습 실험

기록일: 2026-11-18. 사용자 승인 범위의 Redis/Kafka 실험이며 서비스 본체 채택과 구분한다.

## 이유와 구현

FlowHook의 DB 기반 전달 큐를 바로 교체하지 않고, 분산 worker의 한도와 메시지 중복 경계를 합성 데이터로 관찰한다. `experiments/redis`는 Python 표준 라이브러리와 Redis CLI, `experiments/kafka`는 별도 Gradle source set의 Kafka Java client/JDBC를 사용한다. 기존 앱, 수신기, Compose, 사용자 DB 설정은 실험에서 읽거나 바꾸지 않는다.

Redis 실험은 두 개의 실제 프로세스에 시작 barrier를 걸어 메모리별 제한과 공유 Lua 제한을 비교한다. INCR와 첫 PEXPIRE를 한 Lua 실행에 넣어 중단 사이의 만료 누락을 피한다. Redis가 멈추면 fail-open 대신 defer로 분류한다. 실제 worker 예약 기능과 연결하지 않은 정책 실험이다.

Kafka 실험은 별도 PostgreSQL 주문/outbox 트랜잭션, broker ack 후 DB 표시 누락, delivery/aggregate consumer group, DB 멱등 장부와 offset commit 경계를 단언한다. DB 트랜잭션을 끝내고 broker에 발행한다. producer와 consumer를 다시 생성하되, 중단은 표시/commit 생략으로 주입한다. 실제 OS 강제 종료 검증으로 표현하지 않는다.

## 실제 검증

`python3 experiments/redis/run.py` 성공. Redis7.4.2, 두 프로세스가 각12회 요청, limit10/window30초다. 메모리는10+10=20회 허용, 공유 Lua는5+5=10회 허용했다. 공유 카운터24, 측정한 잔여 TTL29464ms, 별도200ms key의 만료를 관찰했다. Redis 정지 후4회는 허용0/defer4였다. [실제 JSON](../experiments/redis-observed.json)에 PID·이미지 digest·시각을 보존했다. 임시 Redis 컨테이너는 삭제했다.

첫 실행에서는 빠른 메모리 작업 두 개가 같은 pool 프로세스로 배정되어 PID 단언에 실패했다. 원인은 pool의 worker 수가 실제 작업을 수행한 프로세스 수를 보장하지 않는 것이었다. 두 작업이 시작 barrier에서 만날 때까지 기다리게 수정한 뒤 서로 다른 두 PID와 모든 단언을 확인했다. 한 프로세스 결과를 두 worker 실험으로 기록하지 않았다.

`./scripts/backend.sh compileKafkaExperimentJava` 성공(22초). `python3 experiments/kafka/run.py` 전체 성공(Gradle 실제 실행27초). Java21.0.10, Kafka broker4.1.0/client4.2.1, PostgreSQL17.5를 사용했다. client는 프로젝트 Boot BOM의 관리 버전이며 실제 이 조합으로 실행했다.

- 잘못된 outbox FK로 주문/outbox가 함께0건으로 롤백됐다. 정상 커밋은 주문1/outbox1이다.
- 첫 발행 ack 뒤 published 표시를 생략하고 새 producer로 재발행했다. 같은 event_id가 실제 broker offsets0/1에 두 번 기록됐다. 이후 outbox published1건을 확인했다.
- delivery group: 첫 소비2건/새 업무1건/offset 미커밋(-1). consumer를 다시 만든 뒤 재소비2건/새 업무0건/커밋 offset2였다.
- 독립 aggregate group: 소비2건/새 업무1건/커밋 offset2. 최종 durable receipt2건/업무2건(group별1)이다.
- [관측 JSON](../experiments/kafka-observed.json), [broker 버전·이미지 digest·제한](../experiments/kafka-environment.json)을 보존했다. 임시 Kafka/PostgreSQL 컨테이너와 전용 볼륨은 삭제했다.

첫 Kafka 준비 시 이미지 다운로드가180초 제한을 넘어 실제 테스트 전에 종료됐다. 준비를 별도600초 한도의 image pull과 짧은 컨테이너 시작으로 나눴다. 다음 준비 실행에서 readiness retry가 래핑된 RuntimeError를 받지 못하는 문제를 발견해 예외 유형을 맞췄다. 두 경우 모두 업무 검증 완료로 기록하지 않았으며, 정리 후 전체 명령을 다시 실행해 위 결과를 얻었다. 실행 비밀번호는 자체 생성한 임시 환경변수로 전달하며 사용자 인증 파일은 읽지 않는다.

## 학습과 작은 과제

- 프로세스 메모리의 limit10은 두 인스턴스에서 전역10을 보장하지 않는다. Lua의 원자적 카운터/TTL과 장애 시 defer를 구분한다.
- outbox는 주문과 발행 의도를 한 DB 트랜잭션으로 묶는다. Kafka 발행과 published 표시 사이 중단은 중복 메시지를 만든다.
- consumer group은 독립 진행 위치다. DB 업무와 offset 사이 중단은 재소비를 만들므로 receipt와 업무를 같은 DB 트랜잭션에서 멱등 처리한다.
- 작은 과제: Redis LIMIT을3으로 바꾸어 memory6/shared3을 확인한다. Kafka delivery의 ON CONFLICT를 제거했을 때 재소비가 실패하는 이유를 설명한 뒤 복원한다.

## 제한과 다음 작업

latency/처리량·HA·실제 외부 결제 효과·다중 partition·운영 Redis/Kafka 도입을 검증하지 않는다. Docker exec가 포함된 요청 시간으로 성능 수치를 만들지 않는다. 단일 broker/replication1은 학습용이다. 실제 서비스 적용에는 bucket 설계/재예약/운영 비용/다중 publisher 선점 등을 별도 검토한다.

실행 절차와 공식 근거는 [Redis 안내](../../experiments/redis/README.md), [Kafka 안내](../../experiments/kafka/README.md)에 있다. 커밋·푸시·배포는 실행하지 않았다.

# Kafka + PostgreSQL outbox 실험

저장소 루트에서 `python3 experiments/kafka/run.py`를 실행한다. Docker, Python 표준 라이브러리, 프로젝트 Java21/Gradle이 필요하다. 공식 Kafka 4.1.0 broker/controller 하나와 PostgreSQL17.5를 임의 이름으로 만들고 `scripts/backend.sh kafkaExperiment`를 실행한다. 임시 비밀번호는 실행마다 생성하며 사용자 DB 설정을 읽지 않는다. 포트는 loopback에만 공개한다. 종료 시 실험이 만든 두 컨테이너와 전용 볼륨만 삭제한다.

Kafka client와 JDBC driver는 프로젝트의 Spring Boot dependency management 버전을 쓴다. Java 파일은 별도 source set이며 서비스 앱에 연결하지 않는다. [실제 관측](../../docs/experiments/kafka-observed.json)과 [이미지·환경](../../docs/experiments/kafka-environment.json)은 모든 단언이 성공한 실행에서 생성한다.

1. 주문 INSERT 다음 잘못된 FK의 outbox INSERT를 실행한다. PostgreSQL의 실제 23503 오류로 둘 다 롤백되어 0건인지 단언한다. 정상 트랜잭션은 주문1/outbox1을 커밋한다.
2. DB 트랜잭션을 끝낸 후 pending outbox를 Kafka에 발행하고 broker ack를 받는다. 첫 번째 발행은 published 표시를 생략해 발행 직후 중단을 주입한다. 새 producer로 재실행하면 같은 event가 offsets0/1에 두 번 저장된다. producer idempotence를 켜도 이 애플리케이션 재전송은 제거되지 않는다.
3. `delivery` group이 두 메시지를 읽는다. `(consumer_name,event_id)` 기본키 receipt INSERT와 업무 장부 INSERT를 같은 DB 트랜잭션에서 커밋한다. 신규 receipt일 때만 업무를 반영하므로 업무는1건이다. offset commit을 생략하고 consumer를 닫아 DB commit 이후 중단을 주입한다.
4. 같은 group의 새 consumer가 offsets0/1을 다시 읽는다. 새 업무는0건이며 이후 offset2를 명시적으로 커밋한다.
5. 독립 `aggregate` group도 두 메시지를 읽어 자신의 업무1건을 커밋한다. 최종 업무는 group별1건, 전체2건이다. delivery group의 commit이 aggregate의 시작 위치를 바꾸지 않는다.

실험은 표시/offset commit을 의도적으로 생략하는 결정적 실패 주입이다. OS 강제 종료나 broker 장애를 실제 발생시켰다는 뜻은 아니다. 외부 결제 API, 다중 partition 순서, publisher 경쟁 선점, Kafka transaction/EOS, HA, 보관 기간·운영 보안·성능은 검증하지 않는다. 단일 broker와 replication1 설정은 학습 전용이다. Kafka와 PostgreSQL 사이의 원자적 commit은 없으므로 재전송과 DB 멱등 처리가 필요하다. 외부 업무 효과에는 별도 멱등 계약이 필요하다.

작은 과제: delivery receipt의 ON CONFLICT를 제거하고 재실행했을 때 중복 처리가 왜 실패하는지 확인한 다음 복원한다. 실제 서비스 도입은 운영 복잡성과 처리량 근거를 검토한 다음 결정한다.

설정 근거: [공식 Docker 실행](https://kafka.apache.org/41/getting-started/docker/), [consumer 설정: group.id, enable.auto.commit, auto.offset.reset](https://kafka.apache.org/41/configuration/consumer-configs/), [Kafka 전달 보장](https://kafka.apache.org/41/design/design/#message-delivery-semantics). 이 실험은 Kafka의 exactly-once 보장을 주장하지 않는다.

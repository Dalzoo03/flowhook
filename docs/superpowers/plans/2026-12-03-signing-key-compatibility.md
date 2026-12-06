# 서명키 호환 버전 A Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 기존 공통키 전달을 유지하면서 개별 키로 저장된 delivery도 처리할 수 있는 호환 기반을 마련한다.

**Architecture:** 가산 스키마와 AES-GCM 보호 저장을 준비하고 delivery가 접수 때 고정한 키를 송신·수신 경로에서 사용한다. NULL 참조만 legacy로 취급한다. A는 제품 경로에서 신규 키 생성·전환을 제공하지 않으며 B 활성화 전까지 모든 일반 접수는 기존 방식이다.

**Tech Stack:** Java 21, Spring MVC/JPA, PostgreSQL, Flyway, 표준 JCA. 추가 암호 라이브러리 없음.

**Spec:** ../../design/ENDPOINT_SIGNING_KEYS.md (상대 링크: [설계](../../design/ENDPOINT_SIGNING_KEYS.md))

## Global Constraints

- 작은 작업 하나씩 구현한다. **이번 계획 후 첫 구현 범위는 A1만**이며 A2/A3 동시 구현은 하지 않는다.
- 계획·구현·검증을 구분한다. 이 문서는 실행 완료 근거가 아니다.
- 외부 HTTP 요청을 DB 트랜잭션 안에서 실행하지 않는다.
- 신규 endpoint 최초 inactive 결정은 **B의 개별 키 발급 경로**에서 적용한다. A에서 기존 생성 기본값을 먼저 바꾸면 기존 데모 계약을 깨므로 변경하지 않는다.
- 기존 endpoint/전달 데이터·파일 키는 수정하거나 삭제하지 않는다. 보호키 자동 생성·원문 로깅 금지.
- pi 실행은 /fh-task, 검증은 flowhook_verify 또는 /fh-check 사용. 직접 실행 환경에서는 기존 scripts/backend.sh 사용 여부와 하네스 가용성을 기록한다.
- 테스트는 해당 구현 작업에서 사용자 요청 범위로 작성·실행하고 새 실행 결과를 보존한다. 커밋·푸시·배포는 별도 사용자 요청 없이는 하지 않는다.

## Review Focus

- 기존 DB 업그레이드 후 NULL 키 전달과 기존 생성 계약 유지 → A1 migration 회귀, A2 송신 회귀.
- 보호키 누락 노드가 정상 작업을 DEAD로 바꾸지 않음 → A2 claim 이전 차단 검사.
- 다른 endpoint 키 참조 및 암호문 바꿔치기 차단 → A1 복합 FK/AAD 검사.
- 알 수 없는 key ID에서 legacy 검증을 시도하지 않음 → A3 receiver 검사.
- 구버전 앱이 새 키 작업을 처리하지 않음 → A3 활성화 닫힘/배포 안내 검사. 실제 혼합 배포는 별도 승인된 격리 실습.

## A1 — 가산 스키마와 AES-GCM 보호 기능 (다음 작은 구현)

**Files:**
- Create: backend/src/main/resources/db/migration/V9__endpoint_signing_keys.sql
- Create: backend/src/main/java/dev/flowhook/signing/SigningKeyCipher.java
- Create: backend/src/test/java/dev/flowhook/signing/SigningKeyCipherTest.java
- Create: backend/src/test/java/dev/flowhook/signing/SigningKeyMigrationTest.java
- Update: docs/STATUS.md 및 새 docs/progress 기록.

**Interfaces:** `SigningKeyCipher(byte[] protectionKey)`; `EncryptedKey encrypt(byte[] signingKey, String aad)`; `byte[] decrypt(EncryptedKey encrypted, String aad)`; `record EncryptedKey(byte[] nonce, byte[] ciphertext)`는 비밀을 출력하는 기본 toString을 제공하지 않는다. 입력과 반환 배열은 방어 복사한다. 알고리즘은 설계의 AES-256-GCM/12바이트 nonce/128비트 tag를 사용한다. key ID 기반 보호키 선택과 파일 로딩은 A2 책임이다.

- [x] 기존 migration 통합 테스트의 격리 DB 패턴을 읽고, V8 데이터→V9 후 기존 endpoint active와 delivery 상태/URL/payload/키 NULL 유지 검사를 먼저 작성한다. 보호키나 원격 DB를 읽지 않는다.
- [x] 키 테이블은 UUID id, bigint endpoint_id, text protection_key_id, bytea nonce/ciphertext, timestamptz created_at를 둔다. id PK, endpoint FK, UNIQUE(endpoint_id,id), UNIQUE(protection_key_id,nonce), nonce 길이 12 및 ciphertext 길이 48(32바이트 원문+16바이트 tag) 제약을 검사한다. endpoints.current_signing_key_id/deliveries.signing_key_id는 nullable UUID이며 각각 endpoint 소속 복합 FK로 묶는다. 삭제 cascade 없음. 기존 값 backfill 없음.
- [x] 타 endpoint 키 연결과 잘못된 nonce/ciphertext 저장이 DB에서 거절되는 테스트를 작성한다. migration 전 실패와 후 성공을 구분해 실행 기록을 남긴다.
- [x] Cipher 테스트: 정상 roundtrip 원문 일치, 동일 입력 재암호화 결과의 서로 다른 nonce, key/AAD/nonce/ciphertext/tag 변조 거절, 잘못된 길이 입력 거절, 입력 배열 변경의 내부 상태 오염 방지를 고정한다. 암호문 예외에 키/AAD 원문을 넣지 않는다.
- [x] 새 테스트의 실패를 확인한 뒤 최소 cipher/migration을 구현한다. 임의 암호문에서 복호화 실패 시 원문을 반환하거나 legacy로 대체하지 않는다.
- [x] 검증: `./scripts/backend.sh test --tests 'dev.flowhook.signing.SigningKeyCipherTest' --tests 'dev.flowhook.signing.SigningKeyMigrationTest' --tests 'dev.flowhook.endpoints.EndpointApiTest' --tests 'dev.flowhook.events.EventApiTest'` 실행. 실제 wrapper 인자 지원을 먼저 확인하고 필요하면 동일 Gradle test 필터로 조정한다. 새 실행/캐시 재사용을 구분해 기록한다.
- [x] `git diff --check` 및 문서 정합성 검사, STATUS/progress 갱신. A1 완료를 endpoint별 키 기능 완료로 보고하지 않는다.

A1에서는 app 기동·생성 API·송신기·receiver·compose·배포 코드를 바꾸지 않는다. 이로써 스키마/암호 기능을 독립 검토할 수 있고 기존 동작 유지 검증 범위가 작아진다.

## A2 — 고정 키 참조로 송신 (A1 후 별도 작은 작업)

**Files:** EventRepository.java, DeliveryTransactions.java, DeliveryService.java, LocalWebhookSender.java, DeliveryWorker.java/기동 설정, signing 패키지 보호키 로더·키 조회 클래스; EventApiTest/DeliveryApiTest/DeliveryWorkerTest, 관련 fixtures.

**Interfaces:** Claim/Reserved에 `Long endpointId`, nullable `UUID signingKeyId`를 추가한다. EventRepository.createDeliveries는 `current_signing_key_id`를 같은 INSERT SELECT로 저장한다. `DeliverySigningKeys.requireReady()`는 참조된 보호키의 로컬 사용 가능성을 검사하고, `sign(Claim claim, byte[] body)`는 nullable key ID에 따라 legacy 또는 고정 키를 사용한다. 서명 결과는 기존 timestamp/signature에 nullable key ID를 더한다. 정확한 생성자 주입은 A2 착수 때 호출자 전체와 함께 확정한다.

- [x] claim 전 readiness 실패 시 claim/HTTP/DEAD 변경 없음, 행 손상은 claim 이후 KEY_UNAVAILABLE→DEAD/HTTP 없음, legacy NULL은 이전 헤더 유지, 새 키는 해당 ID 헤더와 올바른 서명, 타 키 참조 실패 검사를 먼저 작성한다.
- [x] 짧은 DB 조회와 HTTP 경계를 유지해 최소 구현한다. node 설정 오류와 행 인증 실패를 분리한다. 보호키는 app 전용 read-only 파일로만 읽고 자동 생성하지 않는다. nonce 충돌 재암호화는 저장 writer가 없는 A2 범위에서 제외하고 발급 B의 writer에서 최대 3회 후 생성 트랜잭션 실패로 종료한다(049 판단 기록). 전체 nonce 이력이 복원된다는 보장 대신 DB 복원 후 새 보호키 사용 지침을 유지한다.
- [x] 두 송신기 인스턴스에 같은 보호키/DB를 주어 교차 송신, 재시도·재처리 고정 참조, URL 고정/lease/트랜잭션 회귀를 검증한다. 이는 두 VM 실험과 구분한다.


A2 실행 보완: V10 결과값 확장과 보호키 ID별 SHA-256 registry를 추가한다. requireReady/sign에서 실제 파일 값과 registry를 비교해 잘못된 정상 길이 키도 선점 전에 차단한다. registry 쓰기/회전 경로는 B 이후다. 실제 실행 결과는 [049](../../progress/049-signing-key-a2.md)를 따른다.

## A3 — 수신·배포 호환 준비 (A2 후 별도 작은 작업)

**Files:** demo/receiver/Receiver.java, ReceiverDatabase.java, ReceiverTest.java, backend/src/test/java/FlowHookReceiverIntegrationTest.java, infra/compose.azure.yaml, 로컬 compose 위치 확인 후 반영, scripts/container-smoke.py, scripts/deploy-smoke.py, scripts/azure-deploy.py 및 해당 Python tests, infra/AZURE.md, demo/receiver/README.md.

**Interfaces:** receiver는 app 보호키와 분리된 owner-only 키 디렉터리에서 UUID key ID별 Base64 32바이트 키만 로드한다. 등록된 ID는 해당 키 한 개로만 검증한다. 디렉터리 밖 경로 접근은 UUID 파싱으로 차단한다. legacy 허용 범위는 현재 소유 데모 receiver로 한정한다. 보호키 묶음은 receiver 볼륨에 두지 않는다.

- [x] key ID 없음 legacy 정상, 신규 ID 정상, unknown/중복 ID·틀린 키·오래된 timestamp 거절, legacy fallback 없음, 동일 delivery 업무 반영 1회와 receiver 재시작 검사를 먼저 작성한다.
- [x] 기존 v1 HMAC 규약을 유지하며 key ID 선택만 추가한다. receiver 키 원문은 로그/응답으로 노출하지 않는다. 신규 발급 UI/API와 DB 활성화 상태는 B에서 도입하고 A는 신규 발급 경로 자체를 제공하지 않는다.
- [x] compose 권한/마운트와 도구 회귀를 격리 환경에서 확인한다. 자동배포 rollback 하한 A를 B 이전에 도구가 강제할 수 있게 설계·검사한다. 이미지 호환성 표식의 정확한 형식은 이 단계 착수 시 기존 배포 상태 저장 방식에 맞춰 결정한다.
- [x] 운영 전제 기록: 두 receiver 준비, 두 앱 보호키 일치 challenge, 구버전 worker 소멸 확인 후에만 B 활성화. 원격 조회/키 공급/배포는 실제 사용자 요청 때 수행한다.

## 자체 검토와 완료 기준

A 전체 종료 시 신규 키 고정 전달은 격리 fixture로 검증되고 제품 생성 경로는 legacy를 유지한다. 설계의 최초 노출/inactive UI/실제 발급/전환 경쟁/공통 DB 활성화 상태/보호키 회전은 B 이후 범위이며 A 완료 주장에 포함하지 않는다. 신규 키 경로를 여는 순간 A 이전 이미지 rollback 금지가 필요하다.

이 문서는 A1을 바로 구현할 수 있는 세부 계획과 A2/A3의 순서·계약 범위다. A2/A3 파일별 생성자·검증 명령·배포 도구 계약은 착수 전 기존 코드로 구체화한다. 전체 A의 실행 준비가 모두 끝났다고 주장하지 않는다.

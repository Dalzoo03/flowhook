# B1 신규 endpoint 키 최초 발급 계획

> **For agentic workers:** Use executing-plans to implement task-by-task; follow existing test-first workflow. No commit/push/deploy.

**Goal:** 사용자 결정대로 신규 endpoint 키를 최초 한 번 표시하고 비활성 생성한다. 두 앱 이전 전에는 발급을 닫아 둔다.
**Architecture:** V11의 단일 DB 전환 상태(default disabled)와 등록된 활성 보호키 ID를 생성 트랜잭션에서 공유 잠금으로 읽는다. endpoint/암호문/current key 참조는 한 트랜잭션으로 저장한다. 기존 DeliverySigningKeys의 보호키 검증·암호화 기능을 재사용하고 최초 응답 전용 DTO만 원문을 가진다.
**Spec:** [키 설계](../../design/ENDPOINT_SIGNING_KEYS.md), F-03, ① 등록 후 활성화 결정. 기존 endpoint는 변경하지 않는다.

## 범위·파일·검증

- [x] V11 endpoint_signing_configuration(singleton=true PK, enabled=false, protection_key_id FK registry, enabled이면 ID 필수). migration 실행 개수 기대값과 registry TRUNCATE하는 격리 fixtures를 갱신한다. 전환 상태 누락은 fail-closed; 보호키를 자동 생성/등록/전환하지 않는다.
- [x] EndpointSigningKeyApiTest: 활성화 상태에서 신규 inactive/최초 원문/서명키별 독립성/DB 복호화 일치/목록·수정 비노출/no-store, 보호키 누락/오배포 및 nonce 중복 한도 rollback, 소유권/CSRF, 비활성 접수 제외와 명시 활성화 후 고정 key ID를 먼저 검사한다. 기존 EndpointApiTest가 disabled 상태의 생성 호환성을 검증한다.
- [x] EndpointSigningKeys는 configuration()의 FOR SHARE와 issue(project,id,configuration)→Issued(UUID id,String secret)를 제공한다. 표준 SecureRandom 32바이트·UUID, 정해진 AAD. nonce UNIQUE 충돌은 INSERT ON CONFLICT(protection_key_id,nonce) DO NOTHING으로 트랜잭션 abort 없이 재암호화 최대3회. 그 외 오류는 rollback. Issued.toString은 비밀을 출력하지 않는다.
- [x] DeliverySigningKeys.encrypt(protectionId,plain,aad)→EncryptedKey는 등록 fingerprint와 실제 파일을 검증한다. readiness는 enabled config의 활성 보호키까지 검사한다. 엔드포인트 발급이 호출하는 이 로컬 DB/파일 작업에 HTTP는 없다.
- [x] EndpointEntity/Endpoint는 비밀이 아닌 current key UUID를 포함한다. EndpointService.create는 생성 전용 CreatedEndpoint(@JsonUnwrapped Endpoint,String signingKey)로 반환한다. enabled 생성만 inactive→save/flush→키 저장→current 참조 연결한다. 목록/수정은 Endpoint만 반환한다. 생성 응답 no-store, DTO toString redaction.
- [x] console.js 기존 모달/복사 패턴으로 최초 키·ID 표시, 등록 후 수정 화면에서 활성화 안내. close 시 기존 모달 DOM 정리 활용. 비밀을 state/localStorage에 저장하지 않는다. 사용자에게 배포 flag 같은 구현 용어를 노출하지 않는다.
- [x] 표적 RED→GREEN과 전체 JUnit/receiverCheck/assemble을 실행하고 실제 결과를 원본 보존한다. UI는 가능한 로컬 브라우저에서 합성 데이터로 검증한다. STATUS/progress/기능 명세 갱신.

## 재검토·제한

DB 전환 상태/활성 보호키는 운영자가 두 앱 A 호환 배포와 수신기 준비를 확인한 뒤 별도 요청으로 변경한다. 이번에는 테스트 DB에서만 연다. 기존 endpoint 전환·키 분실/비상 재발급·키 회전 UI·실제 두 서버 작업은 B1 밖이며 후속 작업이다. 보호키 ID는 다른 원문으로 재사용하지 않는다. 신규 서명키는 DB만 탈취했을 때 보호하는 것이며 앱 VM 탈취까지 막는 설계는 아니다.

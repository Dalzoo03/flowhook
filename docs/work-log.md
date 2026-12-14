# FlowHook Orchestration Work Log

이 문서는 Antigravity(중재자·관리자), Claude(구현·수정), Codex(독립 리뷰·검증) 간 Orca orchestration 작업 이력을 기록한다.

---

## 현재 기준 상태 (2026-12-05)

- **작업 위치:** `/Users/dalzoo/Desktop/flowhook`
- **브랜치 / 기준 커밋:** `dev` / `1f1ce66`
- **미커밋 변경 범위:** V9~V12 마이그레이션, AES-GCM 서명키 보호 저장(A1), delivery 키 참조 고정·legacy 호환·보호키 검증/선점 차단(A2), receiver key ID 검증·분리 마운트·배포 하한(A3), endpoint별 키 최초 발급·비활성 생성·늦은 모달 방어(B1), 기존 대상 키 준비·명시 전환·분실 재준비(B2), worker 다중 대상 실패 격리·중지/재개·실제 재시도 인수 보완(AC-05/07/08/17).
- **실행 중인 기존 FlowHook 에이전트:** 없음 (확인 완료).
- **기존 검증 기록(사실 구분):**
  - B2 최종 전체 JUnit: 196개 성공 (실패/오류/건너뜀 0)
  - 이후 추가된 worker 인수 테스트 2건 포함 worker 10개 별도 성공 (전체 198개 통합 재실행 미실시)
  - Node UI 10개 성공, Python 배포 테스트 28개 성공
  - 실제 Azure 두 VM 배포·보호키 공급·원격 상태: 미실시/미확인

---

## Task 1: 미커밋 서명키·검증 변경 독립 리뷰 및 전체 검증 실행

- **상태:** 진행 중 (Codex 전달)
- **담당자:** Codex (읽기 전용 리뷰·테스트 실행) / Antigravity (중재·기록)
- **목표:** 현재 `dev`(`1f1ce66` + 미커밋 변경)의 서명키·검증 변경을 요구사항과 대조해 독립 검증하고, 분리 실행된 전체 테스트(JUnit 198개 예상 + Node + Python)를 일괄 실행해 실제 결과를 확보한다.
- **완료 조건:**
  1. 제품 코드·테스트·문서를 수정하지 않고 변경 범위와 요구사항을 대조한 리뷰 결과 보고.
  2. 격리 로컬 환경에서 `./gradlew --no-daemon test receiverCheck assemble`, `node --test scripts/tests/console-secrets.test.mjs`, `python3 scripts/tests/test_deploy_azure.py`, `python3 scripts/tests/test_deploy_demo.py` 실행 및 실제 통과/실패 수치 보고.
  3. Antigravity 1차 리뷰에서 식별된 Low 3건(`DeliverySigningKeys.requireReady()`의 `prepared_signing_key_id` 누락, `DeliveryWorker.runOnce()` 503 루프, `console.js` 모달 닫기 후 `render()` 생략)에 대한 독립 의견 포함.
- **판단 및 대안:**
  - **선택:** Claude 수정이나 다음 작업(AC-03/31) 착수 전에 Codex가 현재 미커밋 상태를 읽기 전용으로 먼저 독립 검증·전체 테스트 실행.
  - **근거:** 리뷰 중 다른 에이전트의 수정을 막아 기준 상태를 보존하고, 196개+10개로 나뉜 검증 공백을 먼저 닫기 위함.
  - **포기한 대안:** 즉시 Claude에게 Low 수정 또는 AC-03/31 구현을 맡기는 안 — 미검증 변경 위에 새 변경이 섞여 회귀 원인 분리가 어려워짐.
- **리뷰 중 충돌 방지:** Codex 검증 완료 전까지 다른 에이전트(Claude 등)의 파일 수정을 보류함.
- **다음 예정 작업 (Task 1 통과/정리 후):**
  - 필요 시 Codex 지적 사항 및 합의된 Low 보완을 Claude가 수정 후 Codex 재검증.
  - 이후 `docs/STATUS.md`의 다음 우선순위인 **AC-03/31(로그 비밀 비노출·한 전달 추적 근거 확인)** 착수.

### Task 1 결과 (Codex 보고 — 2026-12-05)
- **결과:** 완료 (읽기 전용 리뷰·테스트 실행, 코드 변경 없음)
- **확인된 결함 (3건, 추가 결함 없음):**
  1. **P2** `DeliverySigningKeys.java:35-38`: `requireReady()`가 `endpoints.prepared_signing_key_id`의 보호키를 검사하지 않음.
  2. **P3** `DeliveryWorker.java:44-47`: `503` 보호키 오류 시 루프를 중단하지 않고 최대 10건 후보마다 전역 readiness 검사·경고를 반복.
  3. **P3** `console.js:184, 200`: 모달 닫기 후 늦게 도착한 생성 응답에서 비밀 모달 차단과 함께 `render()`도 생략돼 목록이 갱신되지 않음.
- **실제 실행 결과:**
  - `node --test scripts/tests/console-secrets.test.mjs`: exit 0 (10 passed, 0 failed, 0 skipped)
  - `python3 scripts/tests/test_deploy_azure.py`: exit 0 (11 passed, 0 failed, 0 skipped)
  - `python3 scripts/tests/test_deploy_demo.py`: exit 0 (11 passed, 0 failed, 0 skipped)
  - `./gradlew --no-daemon receiverCheck assemble`: exit 0 (BUILD SUCCESSFUL in 4s, loopback Receiver checks passed)
  - `./gradlew --no-daemon test receiverCheck assemble`: `:test`에서 13분 이상 정체(Testcontainers Ryuk 대기 스택 관찰, 원인 미확정)로 중단(exit 143, JUnit 수치 미확정).

---

## Task 2: 서명키 리뷰 지적 3건 최소 수정 및 회귀 테스트 보완

- **상태:** 진행 중 (Claude 전달)
- **담당자:** Claude (구현·테스트) / Antigravity (중재·기록)
- **목표:** Codex와 Antigravity가 공통 확인한 3건(P2 1건, P3 2건)을 최소 변경으로 수정하고 각각 회귀 테스트를 추가한다.
- **범위:**
  1. `DeliverySigningKeys.requireReady()`에 `prepared_signing_key_id` 조건 추가 및 회귀 테스트.
  2. `DeliveryWorker.runOnce()`에서 `503` 수신 시 해당 주기 즉시 중단(`return`).
  3. `console.js`에서 `!current()`일 때 비밀 모달은 열지 않되, 같은 로그인 사용자·같은 프로젝트라면 `await render()`로 목록만 갱신하도록 수정 및 `scripts/tests/console-secrets.test.mjs` 회귀 검증 추가.
- **완료 조건:**
  - 위 3건 최소 수정 완료, 기존 변경 보존, 커밋/푸시/배포 없음.
  - `node --test scripts/tests/console-secrets.test.mjs` 및 `./gradlew --no-daemon receiverCheck assemble` 통과.
  - 관련 JUnit 테스트 실행 시도(3분 이상 정체 시 원인 관찰 후 중단·보고).
- **판단 및 대안:**
  - **선택:** AC-03/31로 넘어가기 전에 현재 서명키 변경에서 확인된 3건을 먼저 정리해 서명키 작업을 깔끔히 마감.
  - **포기한 대안:** 3건을 미루고 AC-03/31을 바로 시작 — 미커밋 변경에 알려진 P2 readiness 빈틈을 남긴 채 새 범위를 얹게 됨.

### Task 2 결과 (Claude 보고 — 2026-12-05)
- **결과:** 수정 완료 (커밋 없음)
- **변경 파일:**
  - `backend/src/main/java/dev/flowhook/deliveries/DeliverySigningKeys.java`: `requireReady()`에 `OR EXISTS (SELECT 1 FROM public.endpoints ep WHERE ep.prepared_signing_key_id=k.id)` 추가.
  - `backend/src/main/java/dev/flowhook/deliveries/DeliveryWorker.java`: `503` 수신 시 경고 로그 1회 후 `return`.
  - `backend/src/main/resources/static/console.js`: `endpointForm`/`keyForm`에서 `!current()`일 때 비밀 모달은 열지 않고 같은 user/project면 `await render()`만 실행.
  - `scripts/tests/console-secrets.test.mjs`: `close`/`new-modal` 시 `rendered=1`, `logout`/`other-project` 시 `rendered=0` 검증 추가.
  - `backend/src/test/java/dev/flowhook/endpoints/EndpointSigningKeyApiTest.java`: `preparedKeyWithMissingProtectionKeyBlocksReadiness` 회귀 테스트 추가.
- **실제 실행 결과:**
  - `node --test scripts/tests/console-secrets.test.mjs`: 10 pass, 0 fail
  - `./gradlew --no-daemon receiverCheck assemble`: EXIT=0 (Receiver checks passed)
  - `./gradlew --no-daemon test --tests dev.flowhook.endpoints.EndpointSigningKeyApiTest`: Docker 미실행(`DockerClientProviderStrategy.java:274`)으로 4초 만에 `initializationError` (신규 JUnit 테스트는 컴파일만 확인, 미실행).

---

## Task 2 재검증 (Codex 전달)
- **상태:** 진행 중 (Codex 재검증)
- **목표:** Claude가 수정한 5개 파일을 읽기 전용으로 독립 리뷰하고, Docker 없이 실행 가능한 검증(`node --test`, `receiverCheck assemble`)을 재확인한다.

### Task 2 재검증 결과 (Codex 보고 — 2026-12-05)
- **결과:** 통과 (추가 결함 없음)
- **검증 근거:** 5개 파일 읽기 전용 리뷰 완료. `node --test scripts/tests/console-secrets.test.mjs` exit 0 (10 pass, 0 fail), `./gradlew --no-daemon receiverCheck assemble` exit 0 (4s, loopback Receiver checks passed).
- **미실행 한계:** 로컬 Docker 미실행으로 Testcontainers JUnit(`preparedKeyWithMissingProtectionKeyBlocksReadiness` 포함)은 미실행 상태.

---

## Task 3: AC-03/31 로그 비밀 비노출 및 한 전달 추적 근거 확인·보완

- **상태:** 진행 중 (Claude 전달)
- **담당자:** Claude (조사·최소 보완·테스트) / Antigravity (중재·기록)
- **선정 근거:** `docs/STATUS.md`의 다음 1순위 작업("AC-03/31의 로그 비밀 비노출·한 전달 추적 근거 확인").
- **목표:**
  1. 현재 코드에서 로그를 통한 비밀(API 키, endpoint 서명키, 보호키, 비밀번호, 세션/CSRF) 노출 가능성과 한 전달의 끝까지 추적 가능성(`traceId`/`deliveryId`/`eventId`)을 점검한다.
  2. 실제 공백이 있으면 최소 변경으로 보완하고, Logback `ListAppender` 또는 `OutputCaptureExtension` 기반의 자동화 테스트로 로그 비밀 비노출과 한 전달 추적을 검증한다.
- **완료 조건:**
  - 기존 미커밋 변경 보존, 커밋/푸시/배포 없음.
  - 수정·추가한 테스트가 컴파일 및 가능한 범위(비-Docker 테스트 포함)에서 통과.
  - Docker 필요 테스트는 컴파일 확인 후 미실행 사유를 명시.

### Task 3 결과 (Claude 보고 — 2026-12-05)
- **점검 결과:** 기존 로그·오류 응답(`ApiErrors`, `EventController`, `DeliveryController`, `DeliveryWorker`, 서명키 예외 등)에 비밀 원문 노출은 없었으나, 이벤트 접수 및 delivery 선점/완료 시점 로그가 없어 한 전달을 로그로 추적할 수 없었음.
- **변경 파일:**
  - `backend/src/main/java/dev/flowhook/deliveries/DeliveryService.java`: `Delivery claimed`(traceId, projectId, deliveryId, attemptId, attempt, endpointId) 및 `Delivery finished`(동일 traceId, deliveryId, attemptId, status, outcome, httpStatus, durationMs, nextAttemptAt) INFO 로그 추가.
  - `backend/src/main/java/dev/flowhook/events/EventService.java`: `Event accepted`(projectId, eventRowId, eventId, deliveries) INFO 로그 추가.
  - `backend/src/test/java/dev/flowhook/deliveries/DeliveryServiceLogTest.java`: 비-Docker 단위 테스트(Mockito + Logback `ListAppender`) 추가.
- **실제 실행 결과:**
  - `./gradlew --no-daemon compileTestJava receiverCheck assemble`: EXIT=0 (Receiver checks passed)
  - `./gradlew --no-daemon test --tests dev.flowhook.deliveries.DeliveryServiceLogTest`: BUILD SUCCESSFUL (1 test, 0 failures, 0 errors)
- **남은 한계:** `traceId`는 각 송신 시도 단위이며, 이벤트→delivery 연결은 DB `deliveries.event_id` 기준. API 키/인증/CSRF 비노출은 코드 점검 기준(통합 테스트 미실행).

---

## Task 3 독립 검증 (Codex 전달)
- **상태:** 진행 중 (Codex 검증)
- **목표:** Claude가 수정·추가한 3개 파일을 읽기 전용으로 리뷰하고 `DeliveryServiceLogTest` 및 `receiverCheck assemble`을 직접 실행해 검증한다.

### Task 3 독립 검증 결과 (Codex 보고 — 2026-12-05)
- **결과:** **수정 필요 (P2 1건 발견)**
- **결함:** `EventService.java:45`에서 사용자 입력 `request.eventId()`를 원문 그대로 INFO 로그에 출력함. `EventJsonValidation`이 개행(`\n`/`\r`)·ANSI 제어문자를 막지 않아 log injection 및 민감 문자열 로그 유입 가능.
- **검증 실행:** `./gradlew --no-daemon test --tests dev.flowhook.deliveries.DeliveryServiceLogTest --rerun-tasks` exit 0 (5s), `./gradlew --no-daemon receiverCheck assemble` exit 0 (4s).
- **조치:** Claude에게 `EventService.accept` 로그에서 원문 `request.eventId()`를 제거하고 내부 `eventRowId`만 기록하도록 수정 및 비-Docker 회귀 테스트 추가를 지시.

### Task 3 수정 1차 결과 (Claude 보고 — 2026-12-05)
- **변경 파일:**
  - `backend/src/main/java/dev/flowhook/events/EventService.java`: `Event accepted` 로그에서 `request.eventId()` 제거, `projectId`, `eventRowId`, `deliveries`만 기록.
  - `backend/src/test/java/dev/flowhook/events/EventServiceLogTest.java`: 개행·`SENTINEL` 포함 `eventId` 접수 시 `eventRowId=5`, `deliveries=2`만 기록되고 `SENTINEL`/`\n`/`\r`이 로그에 없음을 검증하는 비-Docker 테스트 추가.
- **실제 실행 결과:**
  - `./gradlew --no-daemon test --tests dev.flowhook.deliveries.DeliveryServiceLogTest --tests dev.flowhook.events.EventServiceLogTest --rerun-tasks`: BUILD SUCCESSFUL (2 tests, 0 failures, 0 errors)
  - `./gradlew --no-daemon receiverCheck assemble`: EXIT=0 (Receiver checks passed)

---

## Task 3 재검증 (Codex 전달)
- **상태:** 진행 중 (Codex 재검증)

### Task 3 재검증 결과 (Codex 보고 — 2026-12-05)
- **결과:** **통과 (추가 결함 없음)**
- **실제 검증 결과:**
  - `./gradlew --no-daemon test --tests dev.flowhook.deliveries.DeliveryServiceLogTest --tests dev.flowhook.events.EventServiceLogTest --rerun-tasks`: exit 0 (6s, XML 기준 각 1 test, 0 failures, 0 errors, 0 skipped)
  - `./gradlew --no-daemon receiverCheck assemble`: exit 0 (4s, loopback Receiver checks passed)
- **남은 한계:** 로컬 Docker 미실행으로 Testcontainers 기반 전체 JUnit 재실행은 미실시 상태. 커밋·푸시·배포·`docs/STATUS.md` 갱신은 사용자 확인 후 진행.

---

## Task 4: DeliveryWorker 503 조기 중단 단위 테스트 추가 및 상태/인수 문서 갱신

- **상태:** 진행 중 (Claude 전달)
- **담당자:** Claude (단위 테스트·문서 갱신) / Antigravity (중재·기록)
- **선정 근거:** 로컬 Docker 미실행 상태이므로 Testcontainers가 필요 없는 두 가지 남은 공백을 먼저 마무리한다.
  1. Task 2 Codex 리뷰에서 지적된 `DeliveryWorker.runOnce()` 503 조기 중단 회귀 테스트 부재를 비-Docker 단위 테스트로 보완.
  2. Task 1~3 결과를 `docs/STATUS.md`와 `docs/ACCEPTANCE_MATRIX.md`에 사실 그대로(실행 완료 vs Docker 미실행으로 미실행 구분) 반영.
- **완료 조건:**
  - `DeliveryWorkerUnitTest`(Mockito, 비-Docker)에서 후보 2건 이상일 때 첫 건이 `503`을 던지면 두 번째 후보를 호출하지 않고 즉시 중단함을 검증 및 통과.
  - `docs/STATUS.md`와 `docs/ACCEPTANCE_MATRIX.md` 갱신(과거 `docs/progress/046~056` 원문 보존, 미실행 테스트를 통과로 표기 금지).
  - 커밋·푸시·배포 없음.

### Task 4 결과 (Claude 보고 — 2026-12-06)
- **변경 파일:**
  - `backend/src/test/java/dev/flowhook/deliveries/DeliveryWorkerUnitTest.java`: 비-Docker 단위 테스트 2건 추가(`503` 시 두 번째 후보 미호출, `409` 시 두 번째 후보 계속 시도).
  - `docs/STATUS.md`: 2026-12-06 후속 섹션 추가(Task 1~3 결과, 비-Docker 실제 수치, Testcontainers 미실행 한계, `work-log.md` 링크).
  - `docs/ACCEPTANCE_MATRIX.md`: AC-03/AC-31에 2026-12-06 보완 메모 추가(`부분` 판정 유지).
- **실제 실행 결과:**
  - `./gradlew --no-daemon test --tests dev.flowhook.deliveries.DeliveryWorkerUnitTest --tests dev.flowhook.deliveries.DeliveryServiceLogTest --tests dev.flowhook.events.EventServiceLogTest --rerun-tasks`: BUILD SUCCESSFUL (4 tests, 0 failures/errors/skipped)
  - `./gradlew --no-daemon receiverCheck assemble`: EXIT=0 (Receiver checks passed)
  - `node --test scripts/tests/console-secrets.test.mjs`: 10 pass, 0 fail

---

## Task 4 독립 검증 (Codex 전달)
- **상태:** 진행 중 (Codex 검증)

### Task 4 독립 검증 결과 (Codex 보고 — 2026-12-06)
- **결과:** **테스트 통과**, `docs/STATUS.md` 잔존 모순(64행 AC-03/31 미착수 표현, 49행 구 총량, 상단/말미 시점 구분) 지적 → Antigravity가 즉시 반영 완료.
- **실제 검증 결과:**
  - `./gradlew --no-daemon test --tests dev.flowhook.deliveries.DeliveryWorkerUnitTest --tests dev.flowhook.deliveries.DeliveryServiceLogTest --tests dev.flowhook.events.EventServiceLogTest --rerun-tasks`: exit 0 (8s, XML worker 2 + deliveryLog 1 + eventLog 1 = 4 passed, 0 failures/errors/skipped)
  - `./gradlew --no-daemon receiverCheck assemble`: exit 0 (6s, loopback Receiver checks passed)
  - `node --test scripts/tests/console-secrets.test.mjs`: exit 0 (10 passed, 0 failed, 0 skipped)
- **남은 한계:** 로컬 Docker 미실행으로 전체 Testcontainers JUnit 일괄 실행 보류 중. 커밋·푸시·배포 미실시.

---

## Task 5: 로컬 Docker 기반 전체 테스트 일괄 검증 (Codex 전달)

- **상태:** 진행 중 (Codex 실행)
- **담당자:** Codex (읽기 전용 전체 테스트 실행) / Antigravity (중재·기록)
- **배경:** 로컬 Docker Desktop(`29.1.3`, `desktop-linux`) 가동 확인. 그동안 보류됐던 Testcontainers 기반 전체 JUnit(기존 196 + worker 2 + readiness 1 + 비-Docker 단위 4 = 203개 예상)과 Node/Python 테스트를 일괄 실행해 통합 기준을 확정한다.
- **완료 조건:**
  - 제품 코드·테스트·문서 수정 없음, 커밋·푸시·배포 없음.
  - `./gradlew --no-daemon test receiverCheck assemble`, `node --test scripts/tests/console-secrets.test.mjs`, `python3 scripts/tests/test_deploy_azure.py`, `python3 scripts/tests/test_deploy_demo.py`의 실제 종료 코드와 JUnit XML 합산 수치 보고.

### Task 5 1차 실행 결과 (Codex 보고 — 2026-12-06)
- **결과:** **실패 (원인: `backend/build/` 내 중복 복사본 `* 2.*` 파일)**
- **상세:**
  - `cd backend && ./gradlew --no-daemon test receiverCheck assemble`: 28초 만에 exit 1 BUILD FAILED.
  - 원인: `backend/build/resources/main/db/migration/V1__create_endpoints 2.sql` 및 `WebhookSignatureTest 2.class` 등 빌드 출력 디렉터리에 macOS/iCloud 충돌 복사본(`* 2.*`)이 남아 Flyway 중복 버전 오류 및 클래스 로딩 실패 발생.
  - XML 23개 합산: 185 tests, 137 failures, 0 errors, 0 skipped (48 passed — `DeliveryWorkerUnitTest` 2, `DeliveryServiceLogTest` 1, `EventServiceLogTest` 1 통과, `EndpointSigningKeyApiTest` 16건은 Flyway 중복 오류로 컨텍스트 초기화 실패).
  - `node --test scripts/tests/console-secrets.test.mjs`: exit 0 (10 passed, 0 failed)
  - `python3 scripts/tests/test_deploy_azure.py`: exit 0 (11 passed, 0 failed)
  - `python3 scripts/tests/test_deploy_demo.py`: exit 0 (11 passed, 0 failed)
- **조치:** `backend/src`에 `* 2*` 파일이 없는지 확인 후, Codex에게 `./gradlew --no-daemon clean test receiverCheck assemble`로 깨끗한 빌드 출력 기준 전체 재실행을 지시.

### Task 5 최종 결과 (Codex 보고 — 2026-12-06)
- **결과:** **전체 통과 (203/203 JUnit + Node 10/10 + Python 22/22)**
- **실제 실행 결과:**
  - `cd backend && ./gradlew --no-daemon clean test receiverCheck assemble`: exit 0 (`BUILD SUCCESSFUL in 1m 57s`, XML 23개 합산 **tests 203, failures 0, errors 0, skipped 0**).
    - `EndpointSigningKeyApiTest` 16개(신규 `preparedKeyWithMissingProtectionKeyBlocksReadiness` 포함) 통과
    - `DeliveryWorkerUnitTest` 2개, `DeliveryServiceLogTest` 1개, `EventServiceLogTest` 1개 통과
    - `receiverCheck` loopback 및 `assemble` 통과
  - `node --test scripts/tests/console-secrets.test.mjs`: exit 0 (10 passed, 0 failed, 0 skipped)
  - `python3 scripts/tests/test_deploy_azure.py`: exit 0 (11 passed, 0 failed, 0 skipped)
  - `python3 scripts/tests/test_deploy_demo.py`: exit 0 (11 passed, 0 failed, 0 skipped)
- **문서 갱신:** `docs/STATUS.md`에 전체 203개 통합 검증 결과 반영 완료. 커밋·푸시·배포 미실시.

### 로컬 커밋 완료 (2026-12-06)
- **브랜치 / 커밋 SHA:** `dev` / `de8934a` (로컬 커밋만 수행, 원격 푸시·배포 없음)

---

## Task 6: 인수 공백 보완 — AC-04(폐기 API 키·기존 대기 delivery 지속) 및 AC-23(PROCESSING 수동 재처리 거절)

- **상태:** 진행 중 (Claude 전달)
- **담당자:** Claude (테스트 구현·실행) / Antigravity (중재·기록)
- **선정 근거:** `docs/ACCEPTANCE_MATRIX.md`의 남은 `부분` 항목 중 기존 테스트 클래스에 최소 변경으로 결합 검증을 추가할 수 있는 AC-04와 AC-23을 선정.
- **완료 조건:**
  1. **AC-04:** 유효한 API 키로 이벤트를 접수해 `PENDING` delivery를 생성한 뒤, 해당 API 키를 폐기하면 새 이벤트 접수는 `401`로 거절되지만 이미 생성된 기존 `PENDING` delivery는 정상 송신(`SUCCEEDED`)됨을 검증하는 통합 테스트 추가 및 통과.
  2. **AC-23:** `DeliveryManagementTest`에 `PROCESSING` 상태 delivery에 대한 수동 재처리(`POST .../replay`)가 `409 CONFLICT`로 거절되고 상태·시도 횟수·lease가 변경되지 않음을 검증하는 통합 테스트 추가 및 통과.
  3. 추가한 테스트가 실제 Testcontainers로 통과함을 확인(Docker 가동 중). 커밋·푸시·배포 없음.

### Task 6 결과 (Claude 보고 — 2026-12-06)
- **변경 파일:**
  - `backend/src/test/java/dev/flowhook/deliveries/DeliveryApiTest.java`: `revokedApiKeyRejectsNewEventsButExistingPendingDeliveryStillSucceeds` 추가 (AC-04).
  - `backend/src/test/java/dev/flowhook/deliveries/DeliveryManagementTest.java`: `rejectsProcessingReplayWithoutChangingLease` 추가 (AC-23).
- **실제 실행 결과:**
  - `./gradlew --no-daemon test --tests dev.flowhook.deliveries.DeliveryApiTest --tests dev.flowhook.deliveries.DeliveryManagementTest --rerun-tasks`: BUILD SUCCESSFUL in 29s (`DeliveryApiTest` 35 + `DeliveryManagementTest` 7 = 42 tests, 0 failures, 0 errors, 0 skipped). 제품 버그 없음.

---

## Task 6 독립 검증 (Codex 전달)
- **상태:** 진행 중 (Codex 검증)

### Task 6 독립 검증 결과 (Codex 보고 — 2026-12-06)
- **결과:** **보완 필요 (P2 테스트 공백 1건 + `backend/build/` 중복 복사본 재발)**
- **세부:**
  - AC-04 신규 테스트: 유효함.
  - AC-23 신규 테스트(`DeliveryManagementTest.java:105-108`): `lease_expires_at` 불변 비교 누락(P2).
  - 실행: `backend/build/`에 iCloud 충돌 복사본(`V1__create_endpoints 2.sql`)이 재발해 `clean` 없이 실행한 `--rerun-tasks`에서 42/42 컨텍스트 초기화 실패.
- **조치:** Claude에게 `lease_expires_at` 불변 검증을 추가하고 `clean test`로 재실행하도록 지시.

### Task 6 보완 1차 결과 (Claude 보고 — 2026-12-06)
- **변경 파일:** `backend/src/test/java/dev/flowhook/deliveries/DeliveryManagementTest.java` (`status|version|current_round|lease_token|lease_expires_at::text` 전후 스냅샷 일치 검증 추가).
- **실제 실행 결과:** `./gradlew --no-daemon clean test --tests dev.flowhook.deliveries.DeliveryApiTest --tests dev.flowhook.deliveries.DeliveryManagementTest` — BUILD SUCCESSFUL in 30s (35 + 7 = 42 tests, 0 failures/errors/skipped).

---

## Task 6 재검증 (Codex 전달)
- **상태:** 진행 중 (Codex 재검증)

### Task 6 재검증 결과 (Codex 보고 — 2026-12-06)
- **결과:** **통과 (추가 결함 없음)**
- **실제 검증 결과:**
  - `cd backend && ./gradlew --no-daemon clean test --tests dev.flowhook.deliveries.DeliveryApiTest --tests dev.flowhook.deliveries.DeliveryManagementTest`: exit 0 (`BUILD SUCCESSFUL in 30s`, XML 합산 42 tests, 0 failures, 0 errors, 0 skipped).
  - `revokedApiKeyRejectsNewEventsButExistingPendingDeliveryStillSucceeds` (AC-04) 및 `rejectsProcessingReplayWithoutChangingLease` (AC-23, `lease_expires_at` 포함) 모두 통과.
- **문서 갱신:** `docs/ACCEPTANCE_MATRIX.md`의 AC-04, AC-23을 `근거 있음`으로 갱신 완료. 커밋·푸시·배포 미실시.

### Task 6 로컬 커밋 완료 (2026-12-06)
- **브랜치 / 커밋 SHA:** `dev` / `a6b2258` (로컬 커밋만 수행, 원격 푸시·배포 없음)

---

## Task 7: 인수 공백 보완 — AC-33(자원 한도 도달 상태에서 기존 전달 조회·수동 재처리 유지)

- **상태:** 진행 중 (Claude 전달)
- **담당자:** Claude (테스트 구현·실행) / Antigravity (중재·기록)
- **선정 근거:** `docs/ACCEPTANCE_MATRIX.md`의 AC-33("한도 상태에서 조회/재처리까지 결합한 근거 부족") 보완.
- **완료 조건:**
  1. 프로젝트의 이벤트 한도(10,000건) 및/또는 endpoint 한도(10개)에 도달한 상태에서:
     - 새 이벤트 접수(`409 RESOURCE_LIMIT`)와 11번째 endpoint 등록(`409`)은 거절되고,
     - 기존 전달 목록 조회(`GET .../deliveries`), 상세 조회(`GET .../deliveries/{id}`), `DEAD` 상태 기존 전달의 수동 재처리(`POST .../deliveries/{id}/replays`)가 모두 정상 동작(`200`/`202` 및 `PENDING` 전환·`current_round` 증가)함을 검증하는 통합 테스트 추가 및 통과.
  2. `clean test`로 실제 통과 확인. 커밋·푸시·배포 없음.

### Task 7 결과 (Claude 보고 — 2026-12-06)
- **변경 파일:** `backend/src/test/java/dev/flowhook/deliveries/DeliveryManagementTest.java` (`existingDeliveryStaysReadableAndReplayableAtResourceLimits` 추가).
- **실제 실행 결과:** `./gradlew --no-daemon clean test --tests dev.flowhook.deliveries.DeliveryManagementTest` — BUILD SUCCESSFUL in 11s (8 tests, 0 failures, 0 errors, 0 skipped). 제품 버그 없음.

---

## Task 7 독립 검증 (Codex 전달)
- **상태:** 진행 중 (Codex 검증)

### Task 7 재검증 결과 (Codex 보고 — 2026-12-06)
- **결과:** **통과 (추가 결함 없음)**
- **실제 검증 결과:**
  - `cd backend && ./gradlew --no-daemon clean test --tests dev.flowhook.deliveries.DeliveryManagementTest`: exit 0 (`BUILD SUCCESSFUL in 12s`, XML 8 tests, 0 failures, 0 errors, 0 skipped; 최초 보고의 10은 Codex 전사 오류로 정정).
  - `existingDeliveryStaysReadableAndReplayableAtResourceLimits` (AC-33) 통과.
- **문서 갱신:** `docs/ACCEPTANCE_MATRIX.md`의 AC-33을 `근거 있음`으로 갱신 완료. 커밋·푸시·배포 미실시.

### Task 7 로컬 커밋 완료 (2026-12-06)
- **브랜치 / 커밋 SHA:** `dev` / `c69365b` (로컬 커밋만 수행, 원격 푸시·배포 없음)

---

## Task 8: 커밋 `c69365b` 기준 전체 테스트 최종 일괄 검증 (Codex)

- **결과:** **205/206 JUnit 성공 (1건 로컬 Testcontainers PostgreSQL 연결 실패)** + Node 10/10 + Python 22/22 성공
- **실제 실행 결과:**
  - `cd backend && ./gradlew --no-daemon clean test receiverCheck assemble`: exit 1 (`BUILD FAILED in 2m 26s`, XML 23개 합산 **tests 206, failures 1, errors 0, skipped 0**; `:test` 실패로 `receiverCheck`/`assemble` 미도달).
  - 유일한 실패: `dev.flowhook.migrations.FlywayMigrationTest.upgradesV4WithGraceLeaseAndPreservesCountsAndUnknownHistory()` (`FlywayMigrationTest.java:102`) — 로컬 Testcontainers PostgreSQL(`localhost:58460`) `PSQLException` SSL 연결 오류(`SQL State 08P01`). 제품 코드 결함은 아니며 재실행 원인 확정은 미실시.
  - `node --test scripts/tests/console-secrets.test.mjs`: exit 0 (10 passed, 0 failed, 0 skipped)
  - `python3 scripts/tests/test_deploy_azure.py`: exit 0 (11 passed, 0 failed, 0 errors, 0 skipped)
  - `python3 scripts/tests/test_deploy_demo.py`: exit 0 (11 passed, 0 failed, 0 errors, 0 skipped)

### Task 8 보충 재실행 결과 (Codex 보고 — 2026-12-06)
- **실제 실행 결과:**
  - `cd backend && ./gradlew --no-daemon clean test --tests dev.flowhook.migrations.FlywayMigrationTest receiverCheck assemble`: exit 0 (`BUILD SUCCESSFUL in 13s`).
  - `TEST-dev.flowhook.migrations.FlywayMigrationTest.xml`: **tests 4, failures 0, errors 0, skipped 0** (`upgradesV4WithGraceLeaseAndPreservesCountsAndUnknownHistory` 포함 통과).
  - `receiverCheck` loopback 및 `assemble` 통과.
- **기록 원칙:** 직전 전체 실행(205/206 + 1 로컬 Testcontainers 연결 오류)과 이번 표적 재실행(4/4 + `receiverCheck assemble` 통과)은 별도 실행 결과로 구분 보존함.

---

## Task 9: SC-004 — 100개 작업 도중 앱 강제 종료(SIGKILL)·복구 대조 실험 (로컬 격리 Compose)

- **상태:** 진행 중 (Claude 구현·실행)
- **담당자:** Claude (격리 실험 스크립트 작성·실행·원본 보존) / Antigravity (중재·기록)
- **선정 근거:** 남은 항목 중 원격 배포·유료 자원 없이 로컬에서 즉시 완결할 수 있는 핵심 인수 기준 `SC-004`("요구한 100작업 ID/상태 종료 대조는 미실행")를 먼저 해결한다. (Azure `dev` 푸시·배포 및 공개 HTTPS/도메인은 사용자 명시 승인 필요.)
- **완료 조건:**
  1. 격리 로컬 Compose(임시 프로젝트명·임시 포트·종료 시 볼륨 정리)에서 서로 다른 **100개 이벤트**를 접수해 100개 delivery를 생성한다.
  2. 일부 delivery가 처리 중일 때 `app` 컨테이너를 강제 종료(`docker kill -s KILL`)한 뒤 재기동한다.
  3. lease 만료 회수 및 재시도를 거쳐 **100개 delivery ID 전부가 `SUCCEEDED`**에 도달하고, receiver DB에 **고유 business receipt 100건(중복 적용 0, 유실 0)**이 기록됨을 대조한다.
  4. 원본 JSON 결과(100개 ID 대조 요약, 종료 시점 상태, 복구 소요 시간, 정리 성공 여부)를 `docs/experiments/sc004-crash-100/summary.json`에 보존한다.
  5. 원격 자원·`.env` 접근 금지, 커밋·푸시·배포 금지.

### Task 9 결과 (Claude 보고 — 2026-12-06)
- **추가 파일:**
  - `scripts/crash-recovery-100.py`
  - `docs/experiments/sc004-crash-100/summary.json`
- **실제 실행 결과 (`python3 scripts/crash-recovery-100.py`):**
  - exit 0, 소요 `60.3s` (`totalSeconds 59.3`).
  - `docker kill -s KILL app` 직후 스냅샷: `PENDING 96`, `PROCESSING 1`, `RETRY_WAIT 0`, `SUCCEEDED 3`, `DEAD 0` (`midFlightKill=true`).
  - 재기동 readiness: `4.4s`, 종료 후 전체 100건 `SUCCEEDED` 완료: `35.8s` (30초 lease 회수 포함).
  - 최종 대조: `deliveries` 100건 전부 `SUCCEEDED`(100개 `eventId` 1:1 일치), `attempts` `SUCCESS 100` + `UNKNOWN 1`, receiver 고유 delivery **100건**, `business_effects` **100건**(중복 적용 0, in-flight 1건 재수신 포함 총 101회 수신을 멱등성으로 흡수).
  - 정리: 격리 컨테이너·볼륨 잔존 0.

---

## Task 9 독립 검증 (Codex 전달)
- **상태:** 진행 중 (Codex 검증)

### Task 9 독립 검증 결과 (Codex 보고 — 2026-12-06)
- **결과:** **통과 (실제 in-flight 장애 복구·100건 1:1 대조·비밀 비노출 확인)**
- **확인 사항:**
  - `python3 -m py_compile scripts/crash-recovery-100.py`: exit 0.
  - `summary.json`에 비밀 값 없음. 기록된 96 PENDING + 1 PROCESSING + 3 SUCCEEDED → 100 SUCCEEDED, receiver 101 수신 / 100 고유 business_effects, `UNKNOWN 1` 회수가 스크립트 집계와 일치.
  - 향후 재실행 시 개선 메모: `midFlightKill` 판정에 `PROCESSING > 0` 조건을 추가하면 더 엄격함.
- **문서 갱신:** `docs/ACCEPTANCE_MATRIX.md`의 `SC-004`를 `근거 있음`으로 갱신 완료. 커밋·푸시·배포 미실시.

### Task 9 로컬 커밋 완료 (2026-12-06)
- **브랜치 / 커밋 SHA:** `dev` / `b4f30ef` (로컬 커밋 완료)

---

## Task 10: SC-006 대표 포트폴리오 보고서 및 3~5분 시연 대본 작성

- **상태:** 진행 중 (Claude 작성)
- **담당자:** Claude (작성) / Codex (사실·링크·수치 검증) / Antigravity (중재·기록)
- **목표:** 2027년 1학기 인턴 포트폴리오 제출·면접 시연용 대표 보고서(`docs/PORTFOLIO_REPORT.md`)와 3~5분 시연 대본(`docs/DEMO_SCRIPT.md`)을 실제 검증 수치·원본 링크에 근거해 작성하고, `docs/ACCEPTANCE_MATRIX.md`의 `SC-006`을 갱신한다.
- **완료 조건:**
  - 추정·과장 금지, 실제 검증된 수치(205/206 + 4/4 재실행, SC-004 100/100, Node 10/10, Python 22/22, Azure 배포·운영 한계)만 정직하게 기재.
  - 비밀/토큰/실제 IP·키 원문 없음.
  - 커밋·푸시·배포는 Antigravity가 Codex 검증 후 수행.

### Task 10 결과 (Claude 보고 — 2026-12-06)
- **작성·수정 파일:**
  - `docs/PORTFOLIO_REPORT.md`: 프로젝트 개요, 핵심 설계 의사결정, 실제 검증 수치·원본 링크(205/206 + 별도 4/4 재실행, SC-004 100/100, Node 10/10, Python 22/22, Azure 045 근거), 명시적 한계·트레이드오프 정리.
  - `docs/DEMO_SCRIPT.md`: 3~5분 시연 대본(준비·비밀 마스킹 규칙, 0:00~4:30 구간별 화면/명령/설명 포인트).
  - `docs/ACCEPTANCE_MATRIX.md`: `SC-006` 행에 두 문서 링크 연결(실제 사용자 리허설만 남음, `부분` 유지).
- **링크 점검:** 신규 문서 내 14개 상대 링크 모두 실제 파일 존재 확인.

---

## Task 11: `dev` 푸시 및 GitHub Actions → Azure 자동 배포 실행·모니터링

- **상태:** 진행 중 (사용자 명시 승인 완료)
- **목표:** Task 10 로컬 커밋 후 `git push origin dev`로 Azure 자동 배포 파이프라인을 트리거하고, 워크플로 실행 상태와 결과를 확인한다.

### Task 11 결과 (2026-12-06)
- **푸시 커밋:** `dev` `f76fea2` (`1f1ce66..f76fea2`)
- **GitHub Actions `Azure demo CI/CD` (`47632725858`):** **성공 (`success`)**
  - `verify`: 통과 (`3m 26s`)
  - `deploy`: 1차 시도에서 Maven Central 일시적 `429` 발생 후 `--failed` 재실행으로 통과 (`4m 14s`, 불변 이미지 빌드·푸시 및 Azure VM 배포·readiness 완료)
- **남은 운영자 수동 절차 (비밀 원문 비노출 원칙):**
  - 두 VM에 동일 32바이트 AES 보호키 파일(`/app/protection/<id>.key`, mode `600`/`400`) 공급 및 `signing_protection_keys` 테이블에 SHA-256 fingerprint 등록 → 준비 확인 후 `endpoint_signing_configuration`의 `enabled`/`cutover_enabled` 활성화([ENDPOINT_KEY_MIGRATION.md](ENDPOINT_KEY_MIGRATION.md) 참고).

---

## Task 12: 서명키 교체(준비·명시 전환) 콘솔 UI 구현 및 회귀 테스트

- **상태:** 진행 중 (Claude 전달)
- **담당자:** Claude (구현·Node 테스트) / Codex (독립 리뷰·검증) / Antigravity (중재·기록)
- **목표:** 이미 구현된 백엔드 서명키 준비(`POST /api/projects/{project}/endpoints/{id}/signing-keys`)와 명시 전환(`POST /api/projects/{project}/endpoints/{id}/signing-keys/activate`) API를 관리 콘솔(`console.js`)에 연결해, 브라우저에서 기존 endpoint의 서명키 준비 → 원문 1회 확인 → 수신기 등록 확인 후 명시 전환까지 완료할 수 있게 한다.
- **완료 조건:**
  1. 전달 대상 목록(`endpoints` 뷰)에 현재 서명키 ID(또는 legacy 표시), 준비 키 ID(`preparedSigningKeyId`)와 **"새 키 준비"**, (준비 키가 있을 때) **"준비 키 전환"** 액션을 추가한다.
  2. **새 키 준비:** 확인 모달 → `POST .../signing-keys` 호출 → `modalScope()`로 늦은 응답 방어(모달 닫기/로그아웃/프로젝트 변경 시 비밀 모달 절대 미노출, 같은 user/project면 목록만 갱신) → 원문 1회 표시(`signingKeyId`, `expectedUrl`, `signingKey` 복사 버튼) + 목록 갱신.
  3. **준비 키 전환:** `POST .../signing-keys/activate` 모달에서 `signingKeyId`(=`endpoint.preparedSigningKeyId`), `expectedCurrentKeyId`(=`endpoint.signingKeyId ?? null`), `expectedUrl`(=`endpoint.url`), 수신기 등록 완료 체크박스(`receiverReady`) 확인 후 요청 → 성공 시 모달 닫고 목록 갱신, 409 등 오류 시 안내 메시지 표시.
  4. `scripts/tests/console-secrets.test.mjs`에 새 키 준비 모달의 늦은 응답 방어(`none`/`close`/`logout`/`other-project`/`new-modal`) 회귀 테스트 추가 및 통과.
  5. 커밋·푸시·배포 없음.

### Task 12 결과 (Claude 보고 — 2026-12-15)
- **수정 파일:**
  - `backend/src/main/resources/static/console.js`: `revokeKey` 뒤에 `prepareSigningKeyForm`, `activateSigningKeyForm` 추가; `endpoints` 테이블에 서명키 컬럼(현재 키/legacy + 준비 키)과 `새 키 준비`/`준비 키 전환` 버튼 추가.
  - `scripts/tests/console-secrets.test.mjs`: `prepareSigningKeyForm`에 5가지 늦은 응답 시나리오 검증 추가.
- **실제 실행 결과:**
  - `node --test scripts/tests/console-secrets.test.mjs`: **15/15 통과** (실패 0)
  - `cd backend && ./gradlew --no-daemon clean receiverCheck assemble`: BUILD SUCCESSFUL

---

## Task 12 독립 검증 (Codex 전달)
- **상태:** 진행 중 (Codex 검증)

### Task 12 독립 검증 결과 (Codex 보고 — 2026-12-15)
- **검증 실행:** `node --test scripts/tests/console-secrets.test.mjs` **15/15 통과**, `clean receiverCheck assemble` **성공(6s)**.
- **보완 지적:**
  1. `editForm`에 in-flight 재진입 가드(`inFlight`) 추가.
  2. `activateSigningKeyForm`에도 `modalScope()` 가드를 적용해 늦은 응답이 다른 모달을 닫지 않게 방어.
  3. `console-secrets.test.mjs`에 `activateSigningKeyForm`의 경로·method·4필드 payload·미체크 거절·늦은 응답 방어 테스트 추가.
- **조치:** Claude에게 위 3건 최소 보완 지시.

### Task 12 보완 결과 (Claude 보고 — 2026-12-15)
- `editForm` `submitting` 재제출 가드, `activateSigningKeyForm` `modalScope` 가드(오류 경로 포함), `console-secrets.test.mjs` `activateSigningKeyForm` 테스트 3건 추가.
- `node --test scripts/tests/console-secrets.test.mjs`: **18/18 통과**, `clean receiverCheck assemble`: **BUILD SUCCESSFUL**.

---

## Task 12 재검증 (Codex 전달)
- **상태:** 진행 중 (Codex 재검증)

### Task 12 재검증 결과 (Codex 보고 — 2026-12-15)
- **결과:** **통과 (추가 차단 결함 없음)**
- **실제 검증 결과:**
  - `node --test scripts/tests/console-secrets.test.mjs`: exit 0 (**18/18 통과**, 실패·건너뜀 0)
  - `cd backend && ./gradlew --no-daemon clean receiverCheck assemble`: exit 0 (`BUILD SUCCESSFUL in 6s`, loopback `receiverCheck` 통과)

---

## Task 13: Azure 두 VM 보호키 공급 및 서명키 활성화 (2026-12-15)

- **상태:** 완료
- **수행 내용:**
  1. Task 12 (`b71fc5b`, 서명키 준비·전환 콘솔 UI 포함) `dev` 푸시 → GitHub Actions `Azure demo CI/CD` (`49335560870`) 성공(`verify` 3m32s, `deploy` 4m46s).
  2. 로컬 프로젝트 외부 `~/.flowhook-infra/protection-v1.key` (mode `600`, 32바이트 CSPRNG Base64) 생성 — 원문 미출력. 비비밀 SHA-256 fingerprint: `78106f914f8482327309e4c68f398463e99699098a8742d4435392b98e29ec3e`.
  3. Azure NSG `nsg-flowhook-jpe`의 `Allow-SSH-MyIP`를 현재 단일 IP(`/32`)로 갱신.
  4. `vm-flowhook-jpe` (`20.48.36.202`) 및 `vm-flowhook-jpe-2` (`52.140.197.81`) 양쪽의 `flowhook-azure_protection-data` 볼륨에 `v1.key` (`400:10001:10001`, 읽기 전용 마운트 `/app/protection/v1.key`)를 SSH stdin 파이프로 공급하고, 양 VM에서 디코드된 32바이트의 SHA-256 fingerprint 일치 확인.
  5. Azure PostgreSQL `public.signing_protection_keys`에 `v1` fingerprint 등록 및 `public.endpoint_signing_configuration`을 `enabled=true, protection_key_id='v1', cutover_enabled=true`로 갱신.
- **실제 검증 결과:**
  - `vm-flowhook-jpe`: `GET http://127.0.0.1:8080/actuator/health/readiness` → `{"status":"UP"} HTTP=200` (`app`, `receiver` Up)
  - `vm-flowhook-jpe-2`: `GET http://127.0.0.1:8080/actuator/health/readiness` → `{"status":"UP"} HTTP=200` (`app`, `receiver` Up)
- **운영 참고:** 공개 HTTPS/도메인은 사용자 결정에 따라 제외. 두 VM은 매일 03:00 KST 자동 종료 정책을 따름.

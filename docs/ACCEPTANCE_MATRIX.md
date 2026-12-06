# V1 인수조건·검증 근거표

2026-12-01. FUNCTIONAL_SPEC AC01~33 / PRD SC01~06을 기존 코드·실험에 대조한 **초기 근거표**다. 요구사항을 낮추거나 검토만으로 신규 PASS를 부여하지 않는다.

- **근거 있음:** 해당 기대 동작을 다루는 자동 검사/기록을 찾았다. 전체 운영환경·사용자 인수 승인이라는 뜻은 아니다.
- **부분:** 일부 근거는 있지만 요구한 전체 조합·환경·관측이 부족하거나 기능 차이가 있다.
- 실제 실행 시점은 [040](progress/040-session-and-load-observer.md), [041](progress/041-two-app-lb-faults.md), [042](progress/042-github-cd-execution.md)를 따른다. 이번 코드대조와 과거 실행을 구분한다.
- 메서드명은 재검토 가능한 검색 표식이다. 같은 파일의 관련 검사를 함께 읽는다. 앞으로 결합 검증을 추가하면 조건·새 실행 결과·원본을 연결한다.

## AC 33개

| AC | 판정 | 대상 | 코드 근거 | 확인한 범위·공백 |
|---|---|---|---|---|
| AC-01 | 근거 있음 | 로그인·프로젝트·로그아웃 | [AuthApiTest.java](../backend/src/test/java/dev/flowhook/auth/AuthApiTest.java) — `realLoginRotatesSessionAndLogoutInvalidatesIt / projectsCanBeCreatedAndRenamedOnlyByOwner` | 두 테스트로 구성요소 확인; 단일 사용자 시연은 별도 |
| AC-02 | 근거 있음 | 소유권·CSRF | [AuthApiTest.java](../backend/src/test/java/dev/flowhook/auth/AuthApiTest.java) — `ownerScopeAndApiKeyPermissionsAreSeparate / stateChangesRequireCsrf` | DeliveryManagementTest도 조회/재처리404·403 확인 |
| AC-03 | 부분 | API 키 최초 노출·해시 | [AuthApiTest.java](../backend/src/test/java/dev/flowhook/auth/AuthApiTest.java) — `ownerScopeAndApiKeyPermissionsAreSeparate` | 목록 원문 부재·DB 해시 확인; 일반 로그 전체 비밀 비노출 검증은 별도. 2026-12-06: 로그·오류 응답 원문 부재 코드 점검, 접수 로그에서 사용자 eventId 제외(`EventServiceLogTest` 통과); 인증/CSRF 경로 통합 로그 검사·Docker 재실행 미실시로 판정 유지 |
| AC-04 | 근거 있음 | 키 권한·폐기 | [AuthApiTest.java](../backend/src/test/java/dev/flowhook/auth/AuthApiTest.java) — `ownerScopeAndApiKeyPermissionsAreSeparate`, [DeliveryApiTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryApiTest.java) — `revokedApiKeyRejectsNewEventsButExistingPendingDeliveryStillSucceeds` | 폐기키 거절/관리API 거절 확인; 2026-12-06: API 키 폐기 후 새 이벤트 401 거절 및 기존 PENDING delivery 정상 SUCCEEDED 결합 검증 추가·통과 |
| AC-05 | 부분 | 다중 endpoint 독립 전달 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `createsEventAndOnlyMatchingActiveProjectDeliveries` | 대상별 생성 확인; 한 대상만 실패할 때 다른 성공대상 재시도0을 묶은 근거 부족 |
| AC-06 | 근거 있음 | 기존 URL·payload 고정 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `duplicateKeepsOriginalDestinationsAndFrozenUrl` | DeliveryApiTest와DeliveryManagementTest에 고정 송신·현재URL 대비 표시 근거 |
| AC-07 | 부분 | 중지·재개 | [DeliveryApiTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryApiTest.java) — `pausedRetryKeepsScheduleAndAttemptCount` | 대기 보류·예정 유지 확인; 실제 진행 중 중지→호출 완료→재개 전 과정은 미확인 |
| AC-08 | 근거 있음 | 중지 대상 소급 생성 없음 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `createsEventAndOnlyMatchingActiveProjectDeliveries / duplicateKeepsOriginalDestinationsAndFrozenUrl` | 접수 시 활성 대상만 저장, 중복 접수로 대상 추가 안 함 |
| AC-09 | 근거 있음 | 원자적 접수 후 전달 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `createsEventAndOnlyMatchingActiveProjectDeliveries` | Azure 실제 전송과042 CD후smoke로 보완 |
| AC-10 | 근거 있음 | 접수 부분 저장 방지 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `rollsBackEventWhenDeliveryInsertFails` | 격리 PostgreSQL 오류 주입 |
| AC-11 | 부분 | 대상 없는 접수 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `acceptsWithoutDestinations` | API202/delivery0 검증; 대상 없음 화면 상태의 독립 인수 기록 부족 |
| AC-12 | 근거 있음 | 동일 요청100회 동시접수 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `deduplicatesOneHundredConcurrentRequests / duplicateKeepsOriginalDestinationsAndFrozenUrl` | JUnit 동시 동일 요청. Azure100건 순차 서로다른 이벤트와 구분 |
| AC-13 | 근거 있음 | eventId 내용 충돌 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `changedTypeConflicts / differentJsonTypesOrArrayOrderConflict` | 409·원본 유지 검사 |
| AC-14 | 근거 있음 | JSON 동등성·프로젝트 경계 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `comparesObjectsAndNumbersExactly / sameClientIdInAnotherProjectDoesNotCollide` | 배열/숫자/중복키 음성검사 포함 |
| AC-15 | 근거 있음 | 성공 전송 기록 | [DeliveryApiTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryApiTest.java) — `sendsFrozenPayloadAfterClaimCommitAndRecordsSuccess` | 서명은015·실제 Azure는037/042로 보완 |
| AC-16 | 근거 있음 | 서명·수신 멱등성 | [FlowHookReceiverIntegrationTest.java](../backend/src/test/java/dev/flowhook/../../FlowHookReceiverIntegrationTest.java) — `timeoutThenAutomaticRetryReceivesTwiceButAppliesBusinessOnce` | 015 서명변조·시간 경계·고정벡터/수신검사와014·041 수신장부 근거 |
| AC-17 | 부분 | 두 번500 후200 | [DeliveryWorkerTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryWorkerTest.java) — `automaticallyRetriesFailureOnlyWhenDueAndPreservesHistory` | 자동 재시도 근거 있음; 정확히500→500→200의3시도와정책대기 조합은 별도 확인 필요 |
| AC-18 | 근거 있음 | 최대5회·영구실패 | [DeliveryApiTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryApiTest.java) — `fiveFailuresExhaustBudgetAndNeverCreateSixthAttempt` | RetryPolicyTest permanentHttpFailuresAreNotRetried / worker5회 종료 포함 |
| AC-19 | 부분 | 전체HTTP 시간 상한 | [DeliveryApiTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryApiTest.java) — `timesOutDelayedHeaders / wholeTimeoutAlsoBoundsStalledResponseBody` | 응답 지연/중단과분류 확인; 연결지연 조건의 독립 재현 근거 부족 |
| AC-20 | 근거 있음 | 429 Retry-After | [RetryPolicyTest.java](../backend/src/test/java/dev/flowhook/deliveries/RetryPolicyTest.java) — `retryAfterSecondsAndDateAreCappedAndDoNotShortenBackoff` | DeliveryApiTest DB예정시각 반영·본문실패 후헤더 보존 포함 |
| AC-21 | 부분 | 필터·상세·표시 | [DeliveryManagementTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryManagementTest.java) — `paginatesFiltersAndShowsFrozenPayloadCurrentUrlAndBinaryAttempts` | API페이지/잘림/고정URL 확인, 브라우저019; 모든시간대/UNKNOWN/비밀표시 조합 최종 인수 미확인 |
| AC-22 | 근거 있음 | 재처리와 감사 이력 | [DeliveryManagementTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryManagementTest.java) — `replayResetsRoundBudgetKeepsCumulativeAttemptsAndRecoversUnknown / sameKeyReturnsOriginalResultEvenAfterLaterStateChanges` | 동일delivery/과거attempt/요청자·사유·새예산 |
| AC-23 | 근거 있음 | 재처리 상태 제한 | [DeliveryManagementTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryManagementTest.java) — `rejectsPausedNonDeadAndMissingVersion / rejectsProcessingReplayWithoutChangingLease` | PENDING/중지 거절, 성공 상태는 sameKey...의 새키 거절; 2026-12-06: PROCESSING 상태 수동 재처리 409 거절 및 status/version/round/lease_token/lease_expires_at 불변 독립 검증 추가·통과 |
| AC-24 | 근거 있음 | 재처리 경합·요청 키 | [DeliveryManagementTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryManagementTest.java) — `concurrentDifferentKeysCreateExactlyOneRound / sameKeyReturnsOriginalResultEvenAfterLaterStateChanges` | 202/409·원래 결과·키 입력충돌 |
| AC-25 | 근거 있음 | 오래된 버전 거절 | [DeliveryManagementTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryManagementTest.java) — `sameKeyReturnsOriginalResultEvenAfterLaterStateChanges` | 상태/version변경후다른키충돌·원래키결과유지 |
| AC-26 | 부분 | 재시작 후 대기 보존 | [DeliveryWorkerTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryWorkerTest.java) — `resumesPersistedDueRetryWithoutResettingAttemptCount` | 012 실제JVM종료복구/037 컨테이너재시작 보완; PENDING/RETRY_WAIT 모든필드 동일성의 조합은 추가 확인 |
| AC-27 | 근거 있음 | lease 만료·회수 | [DeliveryApiTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryApiTest.java) — `expiredFifthAttemptEndsDeadWithoutResettingBudget / claimGrantsThirtySecondLeaseAndUnexpiredWorkIsNotRecovered` | 012 실제30초 만료 및041 SIGKILL 회수 근거 |
| AC-28 | 부분 | 수신 후 crash·재수신 | [FlowHookReceiverIntegrationTest.java](../backend/src/test/java/dev/flowhook/../../FlowHookReceiverIntegrationTest.java) — `timeoutThenAutomaticRetryReceivesTwiceButAppliesBusinessOnce` | 014 수신기 재시작,041 SIGKILL 수신21/업무20. 매시도 실제crash5회 종료는 미실험 |
| AC-29 | 근거 있음 | worker 경쟁·늦은 결과 방어 | [DeliveryApiTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryApiTest.java) — `sameDeliveryConcurrentRequestsCauseOneHttpCall / expiredPausedWorkIsReservedAndOldOwnerCannotOverwriteNewAttempt` | wrongToken.../onlyOneConcurrentRecovery... 및 두VM실험 |
| AC-30 | 부분 | 허용URL·redirect 제한 | [DeliveryApiTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryApiTest.java) — `blockedUrlsNeverReachReceiver / redirectIsNotFollowed` | 현재 내부HTTP데모. 공개 소유HTTPS 허용목적지 검증은 미구현 |
| AC-31 | 부분 | 추적·비밀 비노출 | [DeliveryMetricsTest.java](../backend/src/test/java/dev/flowhook/observability/DeliveryMetricsTest.java) — `지표/관리접근 검사 및 api 오류 처리 구현` | 운영 로그에서한전달traceId를끝까지추적하고비밀부재를검증한 통합 기록 부족. 2026-12-06: `DeliveryService` 선점/완료 로그가 시도별 traceId·deliveryId·attemptId 공유, URL/payload/본문 부재(`DeliveryServiceLogTest` 비-Docker 통과); 실제 운영·통합 로그 추적과 Docker 재실행 미실시로 판정 유지 |
| AC-32 | 근거 있음 | 입출력 크기·미정의 필드 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `enforcesIdentifierAndUtf8BodyLimits / rejectsInvalidRequestsWithoutSaving` | DeliveryApiTest storesOnly4096ResponseBytesIncludingBinaryData 포함 |
| AC-33 | 근거 있음 | 자원 한도와 기존 작업 유지 | [EventApiTest.java](../backend/src/test/java/dev/flowhook/events/EventApiTest.java) — `duplicateWorksAtCapacityButNewEventIsRejected`, [DeliveryManagementTest.java](../backend/src/test/java/dev/flowhook/deliveries/DeliveryManagementTest.java) — `existingDeliveryStaysReadableAndReplayableAtResourceLimits` | EndpointApiTest 11번째·동시한도 확인; 2026-12-06: endpoint 10개·이벤트 10,000건 한도 도달 상태에서 새 접수/등록 409 거절 및 기존 DEAD 전달 목록·상세 조회 200·수동 재처리 202(PENDING/round 2/replay 1) 결합 검증 추가·통과 |

## SC 6개

| SC | 판정 | 근거와 남은 검증 |
|---|---|---|
| SC-001 첫 전달10분 | 미측정 | 정상 전달 근거와 별개로 안내를 따른 사용자 수행시간 측정 필요 |
| SC-002 AC33충족 | 미완료 | 위 표의부분항목과F-03키관리 등해결후최종인수 |
| SC-003 동일100회 | 자동검사 근거 | EventApiTest의100동시동일요청 검사; Azure다른100건과구분 |
| SC-004 종료100작업 | 근거 있음 | 041은 20건. 2026-12-06: 격리 로컬 Compose에서 `scripts/crash-recovery-100.py` 실행(`docs/experiments/sc004-crash-100/summary.json`) — 100개 서로 다른 이벤트 처리 중 `SIGKILL`(스냅샷 PENDING 96, PROCESSING 1, SUCCEEDED 3) 후 재기동, 35.8초 만에 100/100 `SUCCEEDED`·`eventId` 1:1 일치·receiver 고유 100건/`business_effects` 100건(중복 적용 0, `UNKNOWN` 1 회수) 확인 |
| SC-005 원인파악3분 | 미측정 | 조회·상세구현과별개로SQL없이사용자가원인/조치를찾는시간측정필요 |
| SC-006 보고서·시연 | 부분 | 보고서/CI근거있음; 2026-12-06: 대표 보고서 [PORTFOLIO_REPORT.md](PORTFOLIO_REPORT.md)와 3~5분 시연 대본 [DEMO_SCRIPT.md](DEMO_SCRIPT.md) 작성. 실제 사용자 리허설(시간 측정·녹화) 기록만 남음 |

## AC 외 명세 공백

F-03 endpoint별서명키의생성·최초노출·복구가능한보호저장은미구현. 현재공유파일키이며AC-16서명검증근거로대체하지않는다. 공개HTTPS목적지·데모접근범위도내부HTTP/SSH터널과구분한다.

## 다음 작은 작업

첫기능작업은endpoint별서명키저장설계다. 먼저키생성/보호키보관/기존공유키데이터이전/두앱동일키접근/노출범위/손상시실패/회전책임을정하고최소단위로구현한다. 인수부분항목은기존검사를더읽어근거를확정한뒤필요한조합검사만추가한다. 모든부분항목에무조건새테스트를만들지않는다.

## 2026-12-05 서명키 구현 보완 (초기 근거표 이후)

초기 표의 당시 판정은 보존한다. [048](progress/048-signing-key-a1.md)~[052](progress/052-endpoint-key-issuance.md)에서 보호 저장·고정 참조 송신·receiver key ID 검증·배포 호환 기반과 신규 키 최초 발급/비활성 생성을 로컬로 구현·검증했다. F-03 전체 미구현이라는 초기 기술은 당시 상태이며, 현재는 기존 endpoint 명시 전환·키 분실/비상 절차·실제 두 VM 이전이 남아 있다. 실제 운영 키 공급/전환과 원래 부분 AC의 전체 완료를 주장하지 않는다. 전체 인수 판정은 계속 미완료다.

## 2026-12-05 B2 정상 키 이전 보완

[053](progress/053-endpoint-key-cutover.md)·[운영 절차](ENDPOINT_KEY_MIGRATION.md): 기존 대상 준비·명시 전환/분실 재준비 API와 기본 닫힘 cutover gate를 구현했다. 실제 HTTP 통합에서 전환 전 대기 legacy와 전환 후 개별 키 전달이 함께 성공했다. 과거 전달 키는 유지한다. 실제 두 VM rollout/receiver 공급/운영 전환·유출 사고의 옛 작업 폐기 정책은 남아 있고 전체 인수 완료 판정은 하지 않는다. 다음 근거 보완은 여러 대상 일부 실패·중지/재개·정확한 재시도 조합이다.

## 2026-12-05 다중 대상·중지·실제 재시도 근거 보완

초기 표의 당시 판정은 유지하며 아래는 [054](progress/054-delivery-acceptance.md)의 새 로컬 실행 근거다. 운영 전체 인수/사용자 이해 확인을 대신하지 않는다.

| AC | 최신 로컬 근거 | 실제 확인 범위 |
|---|---|---|
| AC-05 | `DeliveryWorkerTest.isolatesOneFailingEndpointAndRetries500500200WithRealPolicyWaits` | 한 이벤트/두 활성 대상, 성공 대상1시도·재시도0, 실패 대상만500→500→200/3시도 후 성공 |
| AC-07 | `DeliveryWorkerTest.pausesWithInFlightPendingAndRetryThenResumesWithoutRetroactiveDelivery` | 진행 호출 중 중지, 호출 종료 허용, due 이후 pass에서도 retry/pending 보류·필드 유지, 재개 후 처리 |
| AC-08 | 같은 pause/resume 검사 | 중지 중 접수한 이벤트 delivery0, 재개 후 중복 요청에도 소급 생성 없음 |
| AC-17 | 같은 isolated retry 검사 | 실제 선택 jitter 범위, 저장 due, 다음 DB started_at≥due, 정확히3시도·최종 성공; 시각 강제 변경 없음 |

[실행 조건·원본·집계](experiments/acceptance-delivery/summary.json). 최종 worker10개 새 실행이며 전체 앱 suite·원격 다중 서버·공개HTTPS 확인은 아니다. 다음 공백은 로그 비밀 비노출/추적 등이며 전체 AC 완료 판정은 계속 보류한다.

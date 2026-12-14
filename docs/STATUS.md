# FlowHook 현재 진행 현황

기준: **2026-12-05** 기록 통합본 위에 **2026-12-06** 리뷰 보완·AC-03/31 로그 보완(비-Docker 검증)을 반영했다. 원격 서버 상태·성능·비용 측정은 하지 않았다.

**현재 위치:** 핵심 웹훅 서비스와 Azure/자동 배포 기반을 갖췄고, endpoint별 서명키의 로컬 구현·검증과 일부 인수 공백 보완까지 마쳤다. 새 서명키 기능의 실제 두 VM 반영과 V1 최종 인수·사용자 실습은 아직이다.

현재 작업 폴더는 `dev`, 작업 기준 HEAD는 `1f1ce66`이다. 이번 개선은 **미커밋·미추적 파일을 포함한 로컬 변경**이며 커밋·푸시·배포하지 않았다. [이번 기록 점검 원본](experiments/2026-12-05-record-review.json).

## 구현·검증 상태

| 범위 | 확보한 상태 | 남은 경계 |
|---|---|---|
| 핵심 서비스 | Java21/Spring MVC/JPA/PostgreSQL17, 로그인·세션·CSRF·소유권·접수 API 키, 원자적 접수·중복 방지·대상별 전달 | 사용자 직접 재현/설명·최종 인수 |
| 비동기 신뢰성 | DB worker·재시도/backoff/429·DEAD·수동 재처리·lease/UNKNOWN 회수·늦은 결과 방어 | 정확한100개 작업 종료·복구 실험 등 |
| 관리·수신 | 콘솔 조회/필터/이력, HMAC 검증·수신 DB 멱등성 | 운영 로그의 비밀 비노출·한 전달 추적 등 인수 근거 |
| 기존 배포 기반 | Azure 관리형PG·앱VM2대·Nginx·관측, dev 기반 GitHub CI→ECR digest 순차 배포 근거 | 이번 개선 미배포, 현재 원격 상태 미조회 |
| endpoint별 키 | A1~B2 + 콘솔 준비/전환 UI + Azure 두 VM 보호키(`v1`) 공급·활성화(`enabled=true`, `cutover_enabled=true`) 및 readiness `UP` 확인 | 실제 운영 endpoint별 개별 키 발급·수신기 등록 실습 |
| 공개 시연 | SSH 터널을 통한 제한 데모 근거 | 공개 HTTPS/도메인, 최종 사용자 실습·시연 |

기존 운영 근거는 [045](progress/045-dev-deployment.md) 및 [2026-12-01 목표 검토](PROJECT_REVIEW.md)를 따른다. 지금 서버가 켜져 있거나 정상이라는 새 확인은 하지 않았다.

## 이번에 완료한 서명키 작업

- **A1**: AES-GCM 보호 저장, V9 스키마·endpoint 소속 FK, nonce/AAD·변조·데이터 보존 검사. [048](progress/048-signing-key-a1.md)
- **A2**: 접수 때 delivery 키 참조 고정, 개별 키 서명/헤더와 legacy 유지, 보호키 파일·검증값 검사와 선점 차단. [049](progress/049-signing-key-a2.md)
- **A3**: receiver의 key ID별 검증·잘못된 ID fallback 차단, 앱/수신기 키의 분리 read-only 마운트, 배포 rollback 하한 및 실제 로컬 장애 복구 검사. [050](progress/050-receiver-signing-keys.md) · [051](progress/051-signing-deployment-compatibility.md)
- **B1**: 독립 키 최초 발급/no-store·암호화 저장, 새 endpoint 비활성 생성→수신기 등록 후 명시 활성화. 늦은 응답의 키 모달 재등장 방어와 합성 브라우저 검사. [052](progress/052-endpoint-key-issuance.md)
- **B2**: 현재 전달을 유지하는 새 키 준비→명시 전환 API, 분실 재준비, 낡은 후보/기대 키/URL 충돌 방어, 일반 수정과 전환의 공통 잠금. [053](progress/053-endpoint-key-cutover.md)

현재 로컬 스키마는 **Flyway V1~V12**다. 발급 `enabled`와 전환 `cutover_enabled`는 기본 닫힘이며 운영 값은 변경하지 않았다. 정상 전환 후에도 과거 delivery는 옛 키를 유지한다. [설계](design/ENDPOINT_SIGNING_KEYS.md) · [운영 절차/유출 사고 한계](ENDPOINT_KEY_MIGRATION.md).

## 2026-12-06 리뷰 보완·AC-03/31 로그 보완 (로컬, 미커밋)

- **Task 1 서명키 리뷰 3건:** readiness/선점이 준비 키(`prepared_signing_key_id`)의 보호키 누락도 차단, worker는 503(서명 불가)이면 같은 주기 나머지 후보를 시도하지 않음, 콘솔은 늦은 발급 응답에서 비밀 모달 없이 같은 사용자·프로젝트일 때만 목록 갱신.
- **Task 2~3 AC-03/31:** 기존 로그·오류 응답에서 API 키·서명키·보호키·비밀번호 원문 부재를 코드 점검으로 확인. `DeliveryService`에 시도별 `traceId`+deliveryId/attemptId의 선점·완료 INFO 로그, `EventService`에 projectId/eventRowId/deliveries 접수 로그 추가. 사용자 입력 eventId는 log injection 방지를 위해 로그에서 제외.
- **실제 실행 (2026-12-06 전체 일괄):** 로컬 Docker(`29.1.3`) 환경에서 `./gradlew --no-daemon clean test receiverCheck assemble` **203개 성공**(실패/오류/건너뜀 0, 1m57s — `EndpointSigningKeyApiTest.preparedKeyWithMissingProtectionKeyBlocksReadiness`, `DeliveryWorkerUnitTest` 2개, `DeliveryServiceLogTest` 1개, `EventServiceLogTest` 1개 포함), `receiverCheck` loopback·`assemble` 성공, Node 콘솔 회귀 **10개 성공**, Python 배포 테스트(`test_deploy_azure.py` 11개 + `test_deploy_demo.py` 11개) **22개 성공**.
- **한계:** 로그상 이벤트↔delivery 연결은 DB `deliveries.event_id` 경유이며 요청 단위 MDC trace는 없음. 실제 Azure 두 VM 배포·보호키 공급·원격 상태는 미실시. 상세: [작업 로그](work-log.md).

## 마지막 실제 검증 근거

| 검증 | 마지막 확보 결과·원본 |
|---|---|
| 전체 제품 JUnit/receiverCheck/assemble | B2 최종 **196개 성공**, 실패/오류/건너뜀0. [원본](experiments/b2-cutover/summary.json) |
| 이후 worker 인수 보완 | 신규2개 포함 **worker10개 성공**, 실패/오류/건너뜀0. 전체 앱 재실행 아님. [원본](experiments/acceptance-delivery/summary.json) |
| 비동기 UI 회귀 | **Node10개 성공**, 닫기/로그아웃/프로젝트·모달 변경 후 늦은 키 응답 차단. [원본](experiments/b1-issuance/summary.json) |
| 배포 도구 | **Python28개 성공**, 실제 격리 Compose 및 로컬 registry rollback/downgrade 차단. [원본](experiments/a3-deployment/summary.json) |
| 실제 HTTP·브라우저 | 과거 legacy와 새 키 전달 공존·수신 멱등성, 최초 노출/닫기/활성화 실습 근거. [B2](progress/053-endpoint-key-cutover.md) · [B1](progress/052-endpoint-key-issuance.md) |

전체 196개 실행 후 worker 인수 2개, readiness 회귀 1개(Docker 미실행으로 미실행), 비-Docker 단위 4개(4/4 통과)가 추가됐다. 현재 전체를 다시 돌려 모두 성공한 것으로 합산하지 않는다. worker11개로 잘못 센 중간 보고는 XML10개로 정정했고 오류 원본도 보존했다. 테스트 PASS와 코드 리뷰·사용자 이해 확인은 서로 다르다.

## 인수 근거 보완

[054](progress/054-delivery-acceptance.md)에서 AC-05/07/08/17의 결합 검증을 추가했다.

- 한 이벤트의 두 대상 중 실패 대상만500→500→200으로 재시도하고 성공 대상은 재시도하지 않음.
- 중지 중 in-flight 호출은 끝나지만 PENDING/RETRY_WAIT는 실제 due 이후에도 보류·필드 유지.
- 재개 후 기존 작업 처리, 중지 중 접수한 이벤트 소급 생성 없음.
- 실제 jitter 선택·저장 due·다음 시도 시작을 대조. 시각 강제 변경 없음.

[인수 근거표](ACCEPTANCE_MATRIX.md)의 초기 판정은 당시 기록으로 유지하고 최신 보완을 별도로 연결했다. **V1 전체 AC/SC 충족 판정은 아직 없다.**

## 남은 작업과 다음 순서

1. **다음 작은 작업:** 로컬 Docker 실행 후 전체 JUnit(Testcontainers 포함) 일괄 검증 및 AC-03/31 통합 로그 근거 마무리.
2. 나머지 부분 인수조건을 기존 근거와 대조해 필요한 조합만 검증.
3. 실제 두 VM에 호환 버전/보호키/receiver 등록을 적용하고 준비 상태·구버전 요청 drain·전환을 검증. 별도 운영 요청 없이 실행하지 않는다.
4. 공개 HTTPS·도메인과 외부 목적지 정책을 마무리. 내부 HTTP/SSH 터널과 구분한다.
5. 정확한100개 작업 도중 종료·복구, 첫 전달10분·원인 파악3분 사용자 실습, 대표 보고서·3~5분 시연.
6. 사용자 직접 재현·설명·작은 수정으로 학습 완료 확인.

유출 사고의 옛 작업 격리/폐기 정책·교체 전용 UI는 후속이며 정상 키 이전 검증으로 대신하지 않는다. Redis/Kafka/outbox/로컬kind는 기존 격리 실험이고 본체·클라우드K8s 통합 완료가 아니다.

## 운영 한계와 보존 기록

Nginx 진입점 단일장애점, DB HA 꺼짐, DB 백업 복원·장기 부하/알림의 미검증 범위가 남는다. 외부 HTTP exactly-once·엄격한 순서·모든 작업 최종 성공은 보장하지 않는다. 현재 클라우드 상태·비용/크레딧은 미조회다. [운영 안내](../infra/AZURE.md).

- [056 이번 작업 전체 정리](progress/056-session-record-summary.md)
- [055 통합 직전 STATUS 원문](progress/055-status-before-consolidation.md)
- [043 이전 현황 원문](progress/043-status-before-review.md) · [044 정리/인수표](progress/044-cleanup-and-acceptance.md) · [045 dev 배포](progress/045-dev-deployment.md)
- [PRD](PRD.md) · [기능 명세](FUNCTIONAL_SPEC.md) · [로드맵](FLOWHOOK_PROJECT_ROADMAP.md) · [측정 규칙](DEBUGGING_AND_MEASUREMENT.md)

2026-12-15 기준 서명키 준비·명시 전환 콘솔 UI(`b71fc5b`, Node 18/18 통과)와 Azure 두 VM 보호키(`v1`) 공급·활성화(`enabled=true`, `cutover_enabled=true`, 두 VM readiness `UP`)까지 완료했다([작업 로그](work-log.md)). 공개 HTTPS/도메인은 제외한다.

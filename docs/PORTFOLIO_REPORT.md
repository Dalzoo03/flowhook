# FlowHook 포트폴리오 보고서

기준: 2026-12-06, 저장소 문서와 실행 원본에 기록된 사실만 사용했다. 수치는 각 원본 링크의 값이다.

## 1. 개요와 목표

FlowHook은 외부 서비스가 보낸 이벤트를 받아 등록된 수신 대상(endpoint)에 **비동기로 웹훅을 전달**하는 플랫폼이다. Java 21 · Spring MVC · JPA · PostgreSQL 17로 구현했다. 목표는 Java/Spring 백엔드 학습과, 실패·중단에도 전달 상태를 잃지 않는 서비스를 근거와 함께 설명하는 것이다.

주요 기능: 로그인·세션·CSRF·소유권 검사, 해시 저장 API 키로 이벤트 접수, 원자적 접수·중복 방지, 대상별 delivery 생성, DB 기반 worker, 재시도/backoff/429 처리, DEAD 및 수동 재처리, 콘솔 조회·필터·이력, HMAC 서명과 수신기 멱등성. ([현재 상태](STATUS.md))

## 2. 핵심 설계 결정

| 결정 | 이유·트레이드오프 |
|---|---|
| 외부 HTTP를 DB 트랜잭션 밖에서 실행 | 선점(claim) 커밋 → HTTP → 결과 저장(finish)의 단계 분리. 느린 수신자가 DB 연결·잠금을 붙잡지 않게 하는 대신, 송신 후 저장 전 장애 시 결과를 모르는 구간이 생긴다. |
| DB lease와 `UNKNOWN` 회수 | `PROCESSING` 작업에 lease 토큰·만료 시각을 두고 만료 시 시도를 `UNKNOWN`으로 닫고 다시 대기시킨다. 늦게 도착한 옛 결과는 lease 불일치로 거절한다. 그 결과 같은 전달이 **두 번 송신될 수 있다**. |
| 수신기 멱등성 | 데모 수신기는 delivery ID를 기본키로 저장하고 업무 효과를 한 번만 적용한다. at-least-once 송신 + 수신 측 중복 제거로 결과적 1회 적용을 만든다. |
| endpoint별 서명키(AES-256-GCM 보호) | HMAC 송신에는 키 원문이 필요해 해시 대신 AES/GCM(12바이트 nonce, nonce 재사용 금지)으로 암호화 저장한다. 원문은 생성 응답에만 한 번 `no-store`로 노출하고 목록·로그·오류에는 넣지 않는다. 새 키는 준비→명시 전환이며, 기존 delivery는 접수 시 고정된 키를 계속 쓴다. 배포 rollback 하한을 두어 새 키를 모르는 버전으로 되돌리지 못하게 했다. ([설계](design/ENDPOINT_SIGNING_KEYS.md)) |

## 3. 실제 검증 근거

| 검증 | 결과 | 원본 |
|---|---|---|
| 전체 JUnit(Testcontainers 포함) 일괄 실행 | 206개 중 205개 성공, 1개 실패(`FlywayMigrationTest`의 로컬 Testcontainers PostgreSQL SSL 연결 오류, 원인 미확정). 같은 클래스 표적 재실행 4/4 성공 + `receiverCheck assemble` 성공. 두 실행은 별개로 기록. | [작업 로그 Task 8](work-log.md) |
| 콘솔 비동기 비밀 처리(Node) | 10/10 성공 | [작업 로그](work-log.md) |
| 배포 도구(Python) | 22/22 성공 (`test_deploy_azure` 11 + `test_deploy_demo` 11) | [작업 로그](work-log.md) |
| **SC-004 100건 처리 중 강제 종료·복구** | 서로 다른 이벤트 100개 처리 중 app에 `SIGKILL`. 직후 PENDING 96 · PROCESSING 1 · SUCCEEDED 3. 재기동 준비 4.4초, 종료 후 35.8초 만에 100/100 `SUCCEEDED`, eventId 1:1, 시도 SUCCESS 100 + UNKNOWN 1, 수신 101회 중 고유 100건·업무 효과 100건(중복 적용 0). 격리 Compose 1회 실행. | [summary.json](experiments/sc004-crash-100/summary.json) · [스크립트](../scripts/crash-recovery-100.py) |
| Azure 배포(기존 근거) | dev 브랜치 GitHub Actions workflow_dispatch 성공, 두 VM의 app/receiver 이미지가 ECR digest와 일치하고 readiness UP. | [045 기록](progress/045-dev-deployment.md) · [관측 원본](experiments/dev-deployment-observed.json) |
| 인수조건 대조 | AC별 근거·판정 표. V1 전체 충족 판정은 아직 없음. | [ACCEPTANCE_MATRIX](ACCEPTANCE_MATRIX.md) |

## 4. 한계와 트레이드오프

- 외부 HTTP **exactly-once·엄격한 순서·모든 작업 최종 성공은 보장하지 않는다**. SC-004에서도 in-flight 1건이 재송신됐고 수신기 멱등성으로 흡수됐다.
- 운영: Nginx 진입점 단일장애점, DB HA 꺼짐, DB 백업 복원·장기 부하·알림 미검증. 현재 클라우드 상태·비용은 미조회.
- 공개 HTTPS·도메인 미완료(제한 데모는 SSH 터널 경유). endpoint별 서명키 기능은 로컬 구현·검증까지이며 실제 두 VM 반영·운영 전환은 미실행.
- SC-001(첫 전달 10분)·SC-005(원인 파악 3분) 사용자 측정과 3~5분 시연 리허설은 아직 하지 않았다. SC-004는 단일 실행이며 종료 시점이 초반(3/100 완료)이었다.

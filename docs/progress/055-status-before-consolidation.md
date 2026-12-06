# 055 — 현황 통합 전 STATUS 원문 보존

2026-12-05. 최신 현황을 상단부터 재정리하기 직전 원문이다. 아래의 이전 기준일/미구현 표현은 각 기록 당시의 상태이며 현재 판정은 ../STATUS.md를 따른다. 원문 내용은 수정하지 않았다. 원문 안의 상대 링크는 원래 docs/STATUS.md 위치 기준이므로 현재 링크 안내는 상단의 최신 STATUS를 사용한다.

---

# FlowHook 현재 진행 현황

기준일: **2026-12-01**. 기존 문서·코드·검증 기록을 대조했다. 이번 정리는 새 실행/성능/청구 측정이 아니다.

**현재 위치:** 핵심 웹훅 기능 + 제한된 Azure 데모 + GitHub 자동 배포 + 관측·두 앱 장애 실험까지 확보. 원래 V1 전체 인수 완료와 사용자의 학습 숙련 확인은 아직이다.

→ [목표 대비 전체 정리·남은 일](PROJECT_REVIEW.md)

## 구현·실제 검증한 범위

- Java21/Spring MVC/JPA/PostgreSQL17/Flyway V1~V8.
- 로그인·JDBC세션·CSRF·프로젝트 소유권·접수 전용 API 키.
- 이벤트/전달 원자적 저장·동시 중복 접수·고정 URL/payload.
- DB worker·최대5시도·backoff/429·DEAD·수동 재처리·lease/UNKNOWN 회수·늦은 결과 방어.
- HMAC와 수신자 DB 멱등 장부, 정적 관리 화면·검색·시도/재처리 이력.
- Azure 관리형PG와앱VM2대·Nginx 분산. SSH 터널로 접근.
- GitHub CI→ECR commit SHA이미지→두VM digest순차배포 실제 성공. [042](progress/042-github-cd-execution.md).
- Prometheus/Grafana12패널·앱2/호스트2수집. [039](progress/039-grafana-observability.md), [041](progress/041-two-app-lb-faults.md).
- Redis/Kafka/outbox와로컬kind는실제격리실험. 본체/클라우드K8s통합은아님.

## 대표 검증과 수치

| 항목 | 마지막 확보 근거 |
|---|---|
| 제품 테스트 | 040: 로컬JUnit167개 새 실행 성공. 042: 새GitHub runner verify성공; 그때 로컬Gradle은기존결과재사용 |
| 배포 도구 | Python22개 성공·정적 검사. 실패 후보 원격rollback 확인(038) |
| 100건 완료p95 | 앱1대22.630초→2대6.441초, 모두100건성공. 작은조건부표본/0.5초polling포함 |
| 앱 강제종료 | 20건완료·lease회수1건·수신21/업무20 |
| VM2 중단 | LB20/20정상,재시작후두backend복구 |
| 자동배포후 | 실제20건모두성공·두VM이미지일치·관측정상 |

[전체 조건·원본](PROJECT_REVIEW.md#4-확보한-측정-근거). 서로다른실험을일반SLA로표현하지않는다. 수치·시각·조건·원본·실패결과를항상보존한다.

## 원래 목표 대비 남은 핵심

1. 로컬중복50개정리완료:원본유지·프로젝트밖복구보관. [044](progress/044-cleanup-and-acceptance.md).
2. [AC33개/SC6개초기인수근거표](ACCEPTANCE_MATRIX.md)작성완료. 부분검증공백확인,현재전체충족판정없음.
3. 명세의endpoint별서명키보호저장 미구현(현재공유파일키).
4. 공개HTTPS·도메인 미구현. 내부HTTP수신기/터널데모와구분.
5. 첫전달10분·원인파악3분·100작업종료복구·대표보고서/3~5분시연 등의정확한완료조건확인.
6. 사용자의직접재현·설명/작은수정확인. AI구현완료와학습완료를구분.

## 운영 한계

Nginx가VM1에있어진입점단일장애점. DB HA꺼짐. Azure관리형LB/AKS/AWS ALB미구축. DB백업복원·migration후rollback호환성·장기부하/알림미검증. 일반외부URL·공개회원가입·키교체절차미구현. 외부HTTP exactly-once와엄격한순서보장없음.

VM03:00KST자동종료. 디스크/공용IP/DNS/ECR 등별도비용가능;최신크레딧잔액/청구는이번에미조회. [운영 안내](../infra/AZURE.md).

## 다음 작은 작업

폴더중복정리·초기인수표작성완료→endpoint별서명키설계/미충족하나씩해결→대표시연/설명. 추가기능·도구를한번에늘리지않는다. 이번문서정리로커밋·푸시·배포하지않았다.

## 이력 보존과 주요 링크

- [정리 직전 STATUS 전체 보존](progress/043-status-before-review.md): 기존001~042링크·시점별현황과당시미실행표현을유지.
- [제품 요구사항](PRD.md) · [기능 명세](FUNCTIONAL_SPEC.md) · [원래 로드맵](FLOWHOOK_PROJECT_ROADMAP.md)
- [기술 판단](TECHNICAL_DECISIONS.md) · [측정 규칙](DEBUGGING_AND_MEASUREMENT.md)
- [040 세션/관측 회귀](progress/040-session-and-load-observer.md) · [041 부하/장애](progress/041-two-app-lb-faults.md) · [042 실제 CD](progress/042-github-cd-execution.md)
- [043 현황 정리 기록](progress/043-project-review.md)

## 2026-12-01 정리·인수근거표 완료

미추적중복50개(동일48/이전문서2)를프로젝트밖으로이동·해시검증/복구보존. AC33/SC6행과코드·실험근거연결. Gradle4초성공이나test/assemble기존결과재사용,receiverCheck만실제실행. 새JUnit통과로보고하지않는다. 커밋/푸시/배포없음. [044](progress/044-cleanup-and-acceptance.md).

## dev 배포로 전환 — 2026-12-01

main은검증버전보관/dev는개발통합·기존Azure실습환경배포. 현재폴더dev체크아웃. 기존미커밋문서정리도dev에반영. [브랜치운영](BRANCH_WORKFLOW.md)·[045실행기록](progress/045-dev-deployment.md). main배포조건제거/환경허용dev전환완료. dev a3886d0의실제Actions46611970325 verify/deploy성공(175/191초job시간). 두VM배포후확인은045와원본JSON참조.

## 2026-12-03 endpoint별 서명키 설계 초안

[설계 초안](design/ENDPOINT_SIGNING_KEYS.md)·[046 기록](progress/046-endpoint-signing-key-design.md): AES-GCM 보호 저장, delivery 키 참조 고정, 두 앱 호환 버전 선배포와 신규 발급/기존 대상 단계 전환을 제안했다. 사용자 검토 전 초안이며 endpoint별 키는 여전히 미구현이다. 테스트·원격 상태·이전/배포는 새로 확인하지 않았다. 다음은 초안 검토 후 호환 버전 A 범위 확정이다.

사용자 결정: 신규 endpoint는 비활성 생성 후 수신기 키 등록을 거쳐 사용자가 활성화한다. 기존 endpoint 상태는 유지한다. 설계에 반영했으며 구현·검증은 아직이다. [046 결정 기록](progress/046-endpoint-signing-key-design.md).

## 2026-12-03 호환 버전 A 범위 정리

[047](progress/047-signing-key-compatibility-plan.md)·[구현 계획](superpowers/plans/2026-12-03-signing-key-compatibility.md): A1 가산 스키마/AES-GCM, A2 고정 키 송신, A3 수신/배포 호환 준비로 분리했다. 다음 작은 구현은 A1이다. 새 endpoint 비활성 생성은 B 발급 경로에 적용한다. 계획 작성 완료이며 제품 코드·테스트·이전·배포는 미실시다.

## 2026-12-03 A1 구현·로컬 검증 완료

[048](progress/048-signing-key-a1.md): V9 가산 키 저장 구조/endpoint 소속 FK와 AES-GCM 암복호화를 구현했다. 기존 데이터는 NULL legacy 유지. 전체 JUnit171개 새 실행 성공(실패/오류/건너뜀0), receiver 실제 loopback 검사 성공. [원본·조건](experiments/a1-signing/summary.json). endpoint별 키 발급·실제 송신·두 VM 이전은 아직 미구현/미검증이다. 다음은 A2 고정 키 참조 송신. 커밋·푸시·배포 없음.

## 2026-12-05 A2 구현·로컬 검증 완료

[049](progress/049-signing-key-a2.md): 접수 시 delivery 키 참조 고정, 개별 키 복호화/HMAC 송신과 key ID 헤더, legacy 유지, readiness/선점 전 보호키 fingerprint 검증을 연결했다. V10에 KEY_UNAVAILABLE 및 보호키 검증값 registry를 추가했다. 잘못된 보호키를 정상 행 손상으로 오인하는 문제를 추가 RED→수정→재검증했다. 전체 JUnit179개 새 실행 성공(실패/오류/건너뜀0), receiver loopback/assemble 성공. [원본·조건](experiments/a2-signing/summary.json). 다음은 A3 수신기 key ID 검증/배포 호환 준비다. 신규 발급 B·실제 두 VM 이전·원격 검증·배포는 미실시이며 A3 전 신규 키 운영 활성화 금지. 커밋/푸시 없음.

## 2026-12-05 A3a 수신기 검증 완료

[050](progress/050-receiver-signing-keys.md): receiver가 key ID별 등록 키 하나만 검증하고 unknown/중복 ID의 legacy fallback을 차단한다. 전용 키 디렉터리·기존 legacy 호환 유지. 실제 송신→수신/수신기 재시작 멱등성 JUnit2개 및 loopback 검사 성공. [원본](experiments/a3-receiver/summary.json). A3 전체 완료는 아니며 다음은 A3b 배포 마운트/rollback 하한 준비다. 원격·배포·커밋/푸시 없음.

## 2026-12-05 A3b 배포 호환 준비·로컬 검증 완료

[051](progress/051-signing-deployment-compatibility.md): 앱 보호키/receiver 키의 분리 read-only 마운트와 이미지 호환 라벨·영구 rollback 하한을 구현했다. Python28개 성공, 실제 격리 Compose 빌드/기존 전달 성공, 로컬 registry의 crashing update 복구/DB·볼륨 보존 및 incompatible downgrade 차단 성공. [원본·조건](experiments/a3-deployment/summary.json). 스모크의 고정 보고서 덮어쓰기 문제를 수정하고 과거 원본을 복원·신규 결과를 별도 보존했다. A 호환 기반의 로컬 구현은 완료했지만 두 VM 배포/키 공급은 아직이다. 다음은 B1 신규 endpoint 키 최초 발급·비활성 생성. 원격·커밋·푸시·배포·인증 설정 변경 없음. 사용자의 자율 진행 요청에 따라 작은 단위로 계속 진행한다.

## 2026-12-05 B1 신규 키 발급·비활성 생성 완료

[052](progress/052-endpoint-key-issuance.md): DB 공통 전환 상태(default disabled), 신규 endpoint의 독립 키 생성/AES-GCM 저장·최초 원문 응답/no-store·비활성 생성, 콘솔 등록 후 명시 활성화 흐름을 구현했다. 보호키 alias 중복 등록과 늦은 응답의 비밀 모달 재등장을 차단했다. JUnit188개·Node UI10개·receiverCheck/assemble 성공. 합성 실제 브라우저에서 최초 표시/닫기/활성화/지연 응답 방어 확인, 자체 자원 정리. [원본·조건](experiments/b1-issuance/summary.json). 운영 전환 상태·원격 계정/키는 변경하지 않았다. 다음은 기존 endpoint 키 준비/명시 전환 및 분실 시 최소 재발급 경로. 커밋/푸시/배포 없음.

## 2026-12-05 B2 기존 대상 키 준비·명시 전환 완료

[053](progress/053-endpoint-key-cutover.md): 현재 전달/활성 상태를 유지한 새 키 준비, 수신기 등록 확인·기대 current/URL/후보 검증 후 전환, 분실 재준비 API를 구현했다. 일반 수정의 stale key 덮어쓰기를 프로젝트 잠금으로 막고 B2 cutover_enabled는 별도로 기본 닫힘 처리했다. 최종 JUnit196개·Node UI10개·receiverCheck/assemble 성공. 실제 HTTP의 과거 legacy queued/새 키 전달 공존 검증. [원본·조건](experiments/b2-cutover/summary.json)·[운영 절차](ENDPOINT_KEY_MIGRATION.md). 두 VM 운영 전환/원격 키 공급·비상 폐기 정책·교체 UI는 남는다. 다음은 인수표 부분 항목 검증 보완. 커밋/푸시/배포·운영 인증 설정 변경 없음.

## 2026-12-05 AC-05/07/08/17 결합 검증 보완

[054](progress/054-delivery-acceptance.md): 같은 이벤트의 두 대상 중 실패 대상만 실제500→500→200 재시도, 성공 대상 재시도 없음 확인. in-flight/pending/retry 공존 중 중지하고 due 이후에도 보류·필드 보존, 재개 처리·소급 생성 없음 확인. 제품 코드 변경 없이 신규2개 포함 worker10개 새 실행 성공(실패/오류/건너뜀0). [원본·조건](experiments/acceptance-delivery/summary.json). 초기 grep의11개 오집계는 XML10개로 정정했고 원본을 남겼다. 전체 suite/원격 재실행은 아님. 다음은 AC-03/31 로그 비밀 비노출·추적 근거. 커밋/푸시/배포·운영 인증 설정 변경 없음.

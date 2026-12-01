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

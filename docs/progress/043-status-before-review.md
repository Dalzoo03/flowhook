# 043 정리 직전 STATUS 보존본

2026-12-01 현황 정리 전 문서를 그대로 보존한다. 아래의 현재/다음 표현은 기록 당시 기준이며 최신 현황은 ../STATUS.md를 따른다.

# FlowHook 진행 현황

최종 갱신: 2026-12-01. 구현·검증 결과와 미실행 항목을 구분한다. 단계별 과거 기록은 progress에 보존한다.

## 현재 구현 완료

- Java21 / Spring Boot4.1.1 / MVC / JPA / PostgreSQL17 / Flyway V1~V8.
- 로그인·PostgreSQL 세션·CSRF·프로젝트 생성/이름 변경·소유권404.
- 프로젝트별 접수 API 키: 발급 때만 원문, SHA256 해시 저장, 목록/폐기·한도10개.
- 전달 대상 등록/수정/활성 전환. 기존 전달의 URL·payload는 접수 시 값으로 고정.
- API 키 이벤트 접수: 원자적 event/delivery 저장, 동일 입력200/신규202/충돌409, JSON·64KiB·자원 한도 검증.
- 이벤트/전달 페이지와 상세, 전달 status/endpointId/외부eventId 검색, 시도·응답·감사 이력.
- DEAD 수동 재처리: 같은 delivery·본문·URL·누적 이력, 새 회차별5회 예산, version·요청 키·사유/요청자.
- local/demo 자동 worker: 프로젝트1 제한 제거, 짧은 선점/완료 트랜잭션과 외부HTTP 분리, 30초UUID lease와 만료UNKNOWN 회수.
- retry backoff/jitter/429 Retry-After, 최대5회, 응답4KiB·전체HTTP10초·허용 목적지 정책.
- 독립 Java 수신기의 HMAC-SHA256/5분 시각 검증과 전달ID별 DB 업무1회.
- 같은 출처 한국어 관리 화면: 로그인, 프로젝트/대상/키, 이벤트/전달/상세/재처리.
- Actuator readiness/liveness·관리자 전용 metrics/prometheus, 송신counter/timer·DB상태gauge.
- 앱/수신기 비root Docker 이미지와 Compose demo, 수동 이미지 게시·digest 배포/되돌리기 준비 파일.

## 실제 검증 완료

- 최종 `./scripts/backend.sh test receiverCheck assemble`: JUnit162개, 실패·오류·스킵0, loopback 수신기 자체 검사·패키징 성공. 마지막 OpenAPI Bearer 계약도 포함한다.
- 스키마·기존 데이터 보존, 인증/CSRF/소유권/키 권한·폐기, 조회/회차/경합 재처리, 기존 서명·수신자 멱등성·lease 검증.
- 격리 Compose에서 UID10001·비공개키600, 실제 세션로그인→프로젝트/대상/키→접수202→서명송신→수신자업무1건.
- 새 DB의 비밀번호 환경 미지정 시작에서 private file600과 admin 활성화·readinessUP. 개인 인증 파일 내용은 읽거나 출력하지 않음.
- 실제 브라우저: 로그인·전달 상세·DEAD 새회차·원문 안전 표시·프로젝트 생성·로그아웃. 일회용 앱/DB 정리.
- 합성25건: 접수202/완료SUCCEEDED25건, SUCCESS counter+25. 접수p50 10.620ms/p95 12.173ms, 완료관측p50 1709.268ms/p95 3173.171ms(0.5초polling 포함). 작은 로컬 표본이며 운영 성능이 아님.
- Redis 실제2프로세스: 메모리제한 합계20허용, 공유Lua 합계10허용·TTL만료, Redis중단시4건보류/0허용.
- Kafka 실제broker: 주문/outbox 원자성, 게시2회·offset0/1, 재소비에도 consumer별 DB업무1회, 독립2그룹 확인. mark/offset 생략으로 장애 경계를 재현했으며 OS강제종료 검증은 아님.
- kind 실제클러스터: app2Ready, DB정지시 readiness503/liveness200·재시작없음, DB재개복구, Pod삭제후새UID·2Ready, 잘못된이미지rollout실패→undo복구. 자신의 클러스터/임시kubeconfig만 정리.

## 준비했지만 미실행

- 수동 image-publish 워크플로와 immutable digest 기반 deploy-demo.sh를 작성했다. 구문·설정/인자 검증은 했지만 외부 registry 게시·원격배포는 안 했다. 별도 로컬 registry/Compose의 실제 rollback은 029에서 검증했다.
- 배포 대상/예산 미정. 계정·모델·인증 설정, 유료서버/TLS/도메인·운영백업은 변경하지 않았다.
- 이번 수정은 커밋·푸시하지 않았다. GitHub의 기존147개 CI 성공과 이번 로컬162개 검증을 혼동하지 않는다.
- pi 실행/하네스 PASS 확인은 이번 작업에 포함하지 않았다.

## 다음 직접 할 일

1. 기존 구버전 앱/worker를 모두 중지하고 새 앱을 local로 시작한다. 사용자 DB의 V6/V7은 다음 새 앱 시작에 적용된다.
2. http://localhost:8080/ 에서 admin 로그인. 첫 비밀번호는 명시한 값 또는 루트 `.local/admin-password` 파일에서 직접 확인한다. 이미 활성화된 계정은 재시작 때 바뀌지 않는다.
3. 기존 대상 확인→접수 키 발급→새eventId 접수→전달 상세/재처리를 직접 따라간다. [실습](SEND_ONCE.md).
4. 각 실험 기록을 읽고 한 가지씩 직접 재현한다. 다음 제품 단계는 배포 대상 결정과 공개 데모 보호/비밀관리·외부송신 정책 확정이다.

## 제한

일반 외부URL 송신·endpoint별 서명키 발급/암호화/교체·공개회원가입/비밀번호재설정·운영HA는 미구현이다. local은127.0.0.1, Compose demo는내부receiver만 송신한다. 로컬 공유키는 endpoint별 키 관리가 아니다.

Redis/Kafka는 독립 학습 실험이며 서비스 본체의 필수 의존성으로 채택하지 않았다. kind 단일노드/단일PG(emptyDir)는 HA나 영속운영 검증이 아니다. HTTP 중복 가능성이 있고 외부업무의 exactly-once를 보장하지 않는다. 수신기 DB장부만 전달별1회다.

상세 조회는 여러 쿼리 사이의 완전한 시점 스냅샷까지 보장하지 않는다. DB상태gauge는 scrape당5쿼리이므로 대규모 운용 전 집계를 검토한다. 모든 UI 버튼/모바일/접근성 조합·대규모부하·장애시 손실0은 검증하지 않았다. 일반endpoint등록의10개 제한은 API잠금에 의존해 수동SQL로 우회할 수 있다.

## 작업 기록

- [001 기본 골격](progress/001-health-api.md)
- [002 전달 대상 등록·조회](progress/002-endpoints.md)
- [003 PostgreSQL 연결](progress/003-postgresql.md)
- [004 CI·Flyway 도입과 학습 기록](progress/004-ci-flyway.md)
- [005 이벤트 접수·원자적 저장·중복 처리](progress/005-event-ingestion.md)
- [006 Swagger UI](progress/006-swagger.md)
- [007 데모 수신 서버](progress/007-demo-receiver.md)
- [008 로컬 실제 전송 한 번](progress/008-single-delivery.md)
- [009 재시도 예약](progress/009-retry-reservation.md)
- [010 JPA와 요청 DTO 정리](progress/010-jpa-request.md)
- [011 로컬 자동 worker](progress/011-local-worker.md)
- [012 처리 기한·중단 복구](progress/012-lease-recovery.md)
- [013 오늘 작업 Git 반영](progress/013-git-sync.md)
- [014 수신자 멱등 처리](progress/014-receiver-idempotency.md)
- [015 로컬 웹훅 서명](progress/015-webhook-signature.md)
- [016 수신·서명 Git 반영](progress/016-signature-git-sync.md)

- [017 로그인·프로젝트·API 키](progress/017-auth-projects.md)
- [018 이벤트·전달 조회와 DEAD 재처리](progress/018-delivery-management.md)
- [019 관리 화면](progress/019-console.md)
- [020 Docker·CD 준비](progress/020-deployment.md)
- [021 Redis·Kafka 실험](progress/021-redis-kafka.md)
- [022 지표·작은 부하](progress/022-observability-load.md)
- [023 최종 통합 검증](progress/023-service-integration.md)
- [Kubernetes 실제 실험](experiments/kubernetes.md)

## Git 이력 기준

이전 사용자 요청으로 main에 반영된 기준은 e481e6e(기능),43070f2(기록)다. e481e6e의 기존 [GitHub CI](https://github.com/Dalzoo03/flowhook/actions/runs/44028755332)는 두 작업이 성공했다. 이후 이번 변경은 로컬 수정 상태다. 개인.env/.local/빌드·하네스 실행 기록은 Git추적에서 제외한다.

## 실행 확인 — 2026-11-18 15:51 KST

사용자가 접속 실패를 문의한 /api/health는 확인 시HTTP200/{"status":"UP"}였고8080Java리스너가 실행 중이었다. 변경·재시작 없이 확인했고, 사용자 브라우저 증상과 이전 실패 원인은 미확정이다. [추가 확인 기록](progress/023-service-integration.md).

9376의 별도 Docker 측정기에서 호스트 FlowHook은 host.docker.internal:8080으로 접근한다. 컨테이너 내부의 실제health1회 요청200을 확인했으며 부하는 실행하지 않았다.

## 개발 재개 — 2026-11-24

전달 대상 등록의 eventType128자 한도 누락 수정. 경계2건을 포함한 EndpointApiTest17건과assemble성공. 전체162개 재실행은 하지 않았으며 앞선 전체 검증은2026-11-18 결과다. 기존 초과 길이 행은 유지한다. [024 변경·검증 기록](progress/024-endpoint-event-type-limit.md).

## 대상별 전달 검색 보완 — 2026-11-24

V8에(endpoint_id,id DESC)인덱스추가. 격리1만건의실제목록쿼리에서대상필터로버리던1980건을제거하고인덱스로최신21건조회확인. 최신전체JUnit165개·receiverCheck·assemble성공(실패/오류/스킵0). 사용자DB에는직접적용하지않았으며다음새앱시작에Flyway적용된다. 일반CREATE INDEX의쓰기잠금에주의한다. [025 기록](progress/025-delivery-search-index.md).

## 배포 스크립트 검증 — 2026-11-24

종료된배포앱대신다른HTTP서버의200을받아성공처리하는문제를수정했다. 프로젝트컨테이너실행·포트·UP응답을함께검사한다. 실제bash+대체명령제어흐름테스트8개와shell구문검사성공. 전용CI파일추가(GitHub미실행). 당시 실제registry/Compose이미지교체/원격rollback은미검증이었다. 이후 로컬 실통합 검증은029를따른다. [026 기록](progress/026-deployment-readiness-check.md).

## 판단 근거 기록 기준 — 2026-11-24

사용자요청으로향후작업은문제/제약/대안/판단/트레이드오프/책임범위/실측성과/재검토조건을함께남긴다. [기술선택기록](TECHNICAL_DECISIONS.md)에기존주요선택과검색인덱스실측사례를정리했다. 기존기록의사후분석과당시실제검토, AI구현과사용자이해·판단을구분한다.

## 전체 이력과 측정 절차 정리 — 2026-11-24

[전체사후검토](IMPLEMENTATION_REVIEW.md)에001~027전체와Kubernetes의판단/트레이드오프/책임/디버깅/검증성과·미측정을정리했다. [측정절차](DEBUGGING_AND_MEASUREMENT.md)를AGENTS.md에연결해이후변경부터적용한다. 27/27커버리지·로컬링크검사성공. 이번Gradle검증은test/assemble UP-TO-DATE로기존165개결과재사용,receiverCheck는실행성공. 배포스크립트대체검사8개재실행성공. 과거성능실험전부재실행/공개배포/사용자DB변경은하지않았다. [028기록](progress/028-retrospective-measurement.md).

## 실제 배포 복구 검증 — 2026-11-24

026에서남긴registry/Compose이미지교체·rollback공백을별도loopbackregistry/무작위프로젝트에서검증했다. 정상첫배포11.396초,즉시종료후보실패감지/이전digest복구7.857초,readiness·DBmarker·서명볼륨/권한유지확인,PASS. 자신의컨테이너/볼륨/이미지참조정리. 미해결본체오류는기록상없고이번통합실험에서도새제품오류재현없음. 원격배포/DBmigration후rollback/무중단은아직미검증. [029기록](progress/029-real-deployment-recovery.md). 이전의실rollback미검증기록은당시상태로보존한다.

## 2026-11-28 Azure/ECR 배포 준비

- 사용자 화면·보고로 Azure VM 생성과 SSH 접속 완료, Docker 설치 완료 보고. 에이전트가 원격 실행을 검증한 것은 아님.
- 사용자 요청으로 AWS CLI에서 서울 리전 프라이빗 `flowhook-app` ECR 저장소 생성·조회 확인. IMMUTABLE/AES256. 이미지 0개.
- 이미지 push와 Azure 앱 배포는 아직 수행하지 않음. AWS 무료 제공량·크레딧은 확인하지 않았으며 Azure 학생 크레딧과 별도.
- [030 ECR 저장소 생성](progress/030-ecr-repository.md). 다음은 이미지 빌드·업로드 범위 확인 후 실행.

## 2026-11-28 ECR 앱 이미지 업로드 완료

- flowhook-app:20261128-01 linux/amd64 빌드 및 서울 ECR push 완료. digest e3df92314b8e27407d48a886bfd52447256094d2e8950fd453ae6fd0dccd4117, 원격 약161MB.
- Java21 실행·UID10001·JAR 존재, ECR 원격 조회 확인. 현재 미커밋 작업 트리 기반. .dockerignore에 개인 키 확장자 제외 추가.
- 전체 제품 테스트/DB readiness/원격 Azure 앱 실행은 이번에 미수행. receiver 이미지 업로드도 아직. [031 기록](progress/031-ecr-image-push.md).

## 2026-11-28 ECR 수신기 이미지 업로드 완료

- flowhook-receiver:20261128-01 linux/amd64 빌드/push 및 ECR 원격 조회 완료. digest 82f81fe2172f533cd95fe37f5774739a1121667ee135acd87c63ea619807f9f1.
- UID10001/Receiver.class/Java21 확인. HTTP·DB 통합 재검증과 Azure 배포는 미수행. 사용자 요청대로 업로드까지만 진행. [032 기록](progress/032-ecr-receiver-push.md).

## 2026-11-29 Azure CLI 설치

- 사용자 요청으로 Homebrew Azure CLI 설치, az version 2.93.0 확인.
- 로그인·구독 변경·관리형 PostgreSQL 생성은 아직 수행하지 않음. 다음은 사용자 로그인 후 무료 혜택/리전/SKU 확인. [033 기록](progress/033-azure-cli-install.md).

## 2026-11-29 관리형 PostgreSQL 사전 확인

- CLI 로그인/학생 구독 Enabled 및 기존 VNet 확인. Korea Central B1ms 목록 확인, 기존 관리형 PostgreSQL 없음.
- 무료 자격 미확정. 공개 정상가 B1MS 컴퓨팅만 0.026USD/h(730h 약18.98USD), 저장소/DNS 등 별도. 무료 적용 확인 전 신규 DB/네트워크 생성 미수행. [034 기록](progress/034-postgresql-preflight.md).

## 2026-11-29 Azure PostgreSQL 구축 진행 중

- 사용자 화면으로 PostgreSQL 무료 제공량 확인. 전용 delegated subnet과 Private DNS/VNet link 생성 완료. provider 등록 오류와 DNS 이름 검증 오류는 조치.
- DB 첫 생성은 OperationTimedOut 자동 rollback, ResourceNotFound 확인. 동일 무료 사양으로 재시도 중이며 Ready/DB 연결 성공은 아직 아님. 앱 VM은 검증을 위해 실행 중이고 Docker/Compose 확인. [035 기록](progress/035-azure-postgresql.md).

### 035 최종 결과: 서버 생성 미완료

동일 무료 SKU 재시도에서 Korea Central SkuNotAvailable 반환. DB는 자동 정리 Dropping 관측. 앱 VM deallocate 요청으로 원래 중지 상태 복귀 진행. subnet/Private DNS/link는 남음(DNS 비용 가능). 큰 SKU/다른 지역으로 임의 전환하지 않음. 지역/재시도 결정 후 진행해야 함.

## 2026-11-29 Japan East 대안 진행

사용자 자율 해결 요청으로 무료 B1ms 유지하며 Japan East 전용 VNet/subnet/DNS link 준비. pg-flowhook-jpe 생성 요청 후 Provisioning. 한국 앱 VM은 중지 유지, 신규 앱 VM은 DB 성공 전 미생성. Ready/연결 미확인. [036 기록](progress/036-azure-region-recovery.md).

### 036 최종 결과: Japan East 구축 성공

- pg-flowhook-jpe Ready(PostgreSQL17/B1ms/32GB/공용차단), flowhook DB 생성. vm-flowhook-jpe(Ubuntu24.04/B2als_v2), Docker/Compose 설치.
- VM에서 내부IP10.30.1.4/verify-full/TLS1.3 및 SQL 임시테이블 입력·조회·rollback 성공. 앱/수신기 배포·migration·이벤트 전송은 아직 아님.
- SSH는 사용자IP/32만, 앱/DB/수신기 포트 공용 미개방. VM03:00KST 자동종료, 검증 후 할당취소 요청. 한국 VM은 중지 보존.
- DB 무료량 밖 사용 및 DNS/디스크/공용IP 비용 가능. [실행 환경](../infra/AZURE.md), [036 실제 검증](progress/036-azure-region-recovery.md). 다음은 ECR pull·관리형 DB 연결 배포.

036 정리 확인: Japan East VM deallocated, DB list에는 성공한 Japan East 서버만 존재. 개인키 확장자 Git 제외 추가·확인.

## 2026-11-29 Azure 실제 앱 배포 완료

- Japan East vm-flowhook-jpe에서 ECR 기존 digest 앱/수신기 실행. infra/compose.azure.yaml 추가, 로컬DB 컨테이너 없이 관리형 PostgreSQL17 사용.
- DB전용 계정/스키마 분리 및 JDBC verify-full. Flyway8개/readinessUP. 5건접수202→전송SUCCEEDED5→수신업무5, counter+5. 테스트키폐기/대상비활성화.
- 컨테이너restart 후readinessUP/수신업무5보존, UID10001/서명파일600. 로컬SSH터널 http://localhost:18080/ 접속 확인. 사용자admin, 비밀번호는 프로젝트밖 로컬 파일에만 보관.
- VM은 실행 유지/03:00KST 자동종료. 공용앱포트는열지않음. 공개HTTPS/도메인/LB/CD와 원격rollback은 아직. 제품JUnit재실행없음.
- [037 실제 검증](progress/037-azure-deployment.md), [실측](experiments/azure-deployment-smoke.json), [운영](../infra/AZURE.md). 표본5건의p95는운영성능보장이아님.

## 2026-11-29 CI/CD 준비·원격 롤백 검증

- Azure OIDC VM-scoped custom role/AWS OIDC ECR2저장소 role/GitHub demo main제한 구성. 장기키GitHub복사없음. 워크플로/배포스크립트 작성. 로컬제어검사8+payload2, actionlint/shellcheck 통과.
- 보호 매개변수 Linux env 방식 더미검사 후 실제 Azure 재배포 성공. 즉시종료후보의 실패판정·원래digest/manifest복구/readinessUP 확인(전체명령152.044초, SLA아님).
- Git커밋·푸시는 사용자 승인 대기. 실제 GitHub Actions/OIDC 교환 실행은 아직 확인 안 됨. [038 기록](progress/038-azure-ci-cd.md).

## 2026-11-29 Grafana 관측 환경

Prometheus/Grafana/node-exporter digest고정 배포,12패널/API200·app/node scrape up·HTTP/송신histogram시계열 확인. 관리포트loopback/SSH터널전용. Mac tar ._메타파일로Grafana재시작실패를재현·제거후정상확인. [039](progress/039-grafana-observability.md). 아직 운영p95/개선율측정아님. GitHubCI실제실행은승인대기와구분.

## 2026-12-01 재개·세션/관측 회귀 수정

VM2앱배포·동일서명키/공유DB설정, Nginx20요청각10분산확인. 부하도구완료관측편향과stateless체인의세션ID회전문제를각각재현·수정. 신규인증회귀2개포함JUnit167실제실행/수신기검사/빌드성공. 수정이미지배포·100건비교·장애실험은진행중이며완료로표시하지않음. [040](progress/040-session-and-load-observer.md).

## 2026-12-01 앱2대·부하 비교·앱 강제 종료 검증

- 수정앱 digest5fcbfbde… 두VM배포/readiness확인. Nginx20요청각10분산, Grafana12패널/앱·호스트2대수집 구성.
- 동일100건 실험 모두202100/SUCCEEDED100/counter+100. 완료관측p95 1대22.630초→2대6.441초, 접수p95 370.212→365.926ms. 작은 순차표본이며 운영SLA/일반성능보장아님.
- app1 SIGKILL 후 readiness20/20성공, lease만료1건회수·20건완료, 수신21회/업무20건. 원래설정·실험키/대상정리확인.
- 전체JUnit167 실제실행 성공은040기록을따른다. 이번실험을위해전체제품테스트를중복실행하지않음. GitHub실제CD는Git승인대기, 미실행. [041 결과·한계](progress/041-two-app-lb-faults.md).

추가: VM2실제할당취소중LB20/20정상, VM시작후두backend분산복구확인. Python22검사·워크플로/셸정적검사성공. Grafana최종점검에서메모리압박/응답timeout발견하여컨테이너한도384→768MiB조정후재검증중(041).

최종확인:Grafana한도조정후health137.91ms/대시보드186.35ms·12패널정상, Prometheus앱2/호스트2모두up, LB readinessUP. 두VM실행복구/03:00KST자동종료유지. 실제GitHub Actions는아직실행하지않음.

## 수치 기록 상시 요청 — 2026-12-01

측정·조회·계산하여보고하는수치는원본과조건/단위/시각/실패결과를항상보존한다. AGENTS.md와[측정절차](DEBUGGING_AND_MEASUREMENT.md)에반영. 기존앱2대실험수치는[041](progress/041-two-app-lb-faults.md)과연결JSON에보존. 문서수정만수행.

## GitHub 자동 배포 실행 승인 — 2026-12-01

사용자가커밋·푸시및실제CD실행을승인하여진행중. 로컬Gradle은기존결과재사용, receiverCheck실행성공/Python22개12.384초성공. 원격실제결과는[042](progress/042-github-cd-execution.md)에추가기록한다.

## GitHub 자동 배포 실제 성공 — 2026-12-01

main5507f3c푸시→GitHub verify성공→OIDC/ECR게시→두VM순차배포/readiness성공. 최초인증실패는GitHub immutable subject불일치로확인하여기존AWS/Azure의정확한subject만수정, attempt2성공. verify184초/deploy186초는job시간이며SLA아님. 배포후20건모두202/SUCCEEDED·counter+20/실험키·대상정리성공. 두VM실행digest와commit ECR일치, Grafana12패널/4target up확인. [042 원인·수치·원본](progress/042-github-cd-execution.md). 이전미실행기록은당시상태로보존.

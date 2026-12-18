# FlowHook

![Java](https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-MVC%20%2F%20JPA-6DB33F?logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-4169E1?logo=postgresql&logoColor=white)
![Flyway](https://img.shields.io/badge/Flyway-V1--V12-CC0200?logo=flyway&logoColor=white)
![CI/CD](https://img.shields.io/badge/CI%2FCD-GitHub_Actions_%E2%86%92_Azure-2088FF?logo=githubactions&logoColor=white)

> 이벤트를 원자적으로 접수하고, **트랜잭션 밖 비동기 HTTP 전달 · 지수 백오프 재시도 · Lease 장애 복구 · Endpoint별 AES-256-GCM 서명키**를 제공하는 웹훅 전달 플랫폼.

---

## 클라우드 인프라 아키텍처

![FlowHook Cloud Infrastructure Architecture](docs/assets/cloud-architecture.svg)

## 애플리케이션 전달 흐름

```mermaid
flowchart LR
    Client["Producer (API Key)"] -->|POST /v1/events| API["FlowHook API\n(Spring MVC)"]
    API -->|1. 원자적 저장 + 키 고정| PG[("PostgreSQL 17\n(Flyway V1~V12)")]
    Worker["DB Polling Worker"] -->|2. Claim + 30s Lease| PG
    Worker -->|3. 트랜잭션 밖 HTTP + HMAC| Receiver["Webhook Receiver\n(Key ID 검증 · DB 멱등성)"]
    Worker -->|4. 결과 기록 / 재시도 / DEAD| PG
    Console["Web Console\n(Session + CSRF)"] -->|관리 · 조회 · 수동 재처리| API
```

### 주요 설계 결정
- **트랜잭션 밖 외부 HTTP:** DB 커넥션 고갈을 막기 위해 `claim` → 커밋 → 외부 HTTP(연결 2초 / 요청 5초 / 전체 10초) → `finish`로 트랜잭션을 분리했습니다.
- **장애 복구와 멱등성:** `PROCESSING` 작업에 30초 `lease_token`을 부여해 프로세스 강제 종료 시 만료 회수(`UNKNOWN` → `RETRY_WAIT`)하며, 수신기는 DB 유니크 제약으로 중복 수신을 흡수합니다.
- **Endpoint별 서명키 보호 저장:** 32바이트 HMAC 키를 **AES-256-GCM**(고유 12바이트 nonce + 서버 결정 AAD)으로 암호화 저장하고, 보호키 SHA-256 fingerprint 검증 및 `prepared_signing_key_id` 기반 무중단 준비·명시 전환·롤백 하한을 구현했습니다.
- **비밀 비노출 경계:** API 키와 서명키 원문은 최초 생성 응답(`Cache-Control: no-store`)에만 1회 노출하며, 목록·수정·로그·오류·`toString()`에서 원문을 차단했습니다.

---

## 빠른 실행 (로컬)

Docker Desktop 실행 후 프로젝트 루트에서:

```bash
# 1. PostgreSQL + 데모 수신기 기동
docker compose --profile db up -d postgres
./scripts/receiver.sh

# 2. 다른 터미널에서 백엔드 기동 (Flyway V1~V12 자동 적용)
SPRING_PROFILES_ACTIVE=local ./scripts/backend.sh
```

- 콘솔 접속: `http://localhost:8080/` (`admin` / `FLOWHOOK_ADMIN_PASSWORD` 또는 `.local/admin-password`)
- 이벤트 접수: 콘솔에서 API 키 발급 후 `Authorization: Bearer <API_KEY>` 헤더로 `POST /v1/events` 호출

---

## 검증 현황

| 영역 | 실제 검증 결과 | 근거 |
|---|---|---|
| **백엔드 JUnit (Testcontainers)** | 커밋 `c69365b` 일괄 실행 **205/206** (로컬 컨테이너 일시 SSL 오류 1건) + `FlywayMigrationTest` 표적 재실행 **4/4 통과** · `receiverCheck assemble` 통과 | [작업 로그](docs/work-log.md) |
| **100건 강제 종료·복구 (SC-004)** | 100개 이벤트 처리 중 `SIGKILL`(PENDING 96 / PROCESSING 1 / SUCCEEDED 3) → 재기동 `35.8s` 만에 **100/100 `SUCCEEDED`**, 수신기 고유 업무 적용 **100건(중복 0)** | [원본 JSON](docs/experiments/sc004-crash-100/summary.json) |
| **프론트엔드 비밀 모달·전환 UI 회귀** | 닫기·로그아웃·프로젝트/모달 전환 후 늦은 응답 차단 및 키 준비/전환 UI 검증 **Node 18/18 통과** | [테스트](scripts/tests/console-secrets.test.mjs) |
| **배포·롤백 하한 도구** | 격리 Compose·로컬 레지스트리 다운그레이드 차단 **Python 22/22 통과** | [배포 스크립트](scripts/deploy-azure.sh) |
| **CI / CD (Azure)** | `dev` 푸시 → GitHub Actions `verify` + `deploy` 성공(GHCR 불변 이미지 · Azure VM 배포 · readiness 통과) | [워크플로](.github/workflows/azure-deploy.yml) |

---

## 문서 바로가기

- **포트폴리오 핵심:** [대표 포트폴리오 보고서](docs/PORTFOLIO_REPORT.md) · [3~5분 시연 대본](docs/DEMO_SCRIPT.md)
- **현황 및 검증:** [진행 현황](docs/STATUS.md) · [인수 근거표](docs/ACCEPTANCE_MATRIX.md) · [작업 로그](docs/work-log.md)
- **설계 및 운영:** [Endpoint 서명키 설계](docs/design/ENDPOINT_SIGNING_KEYS.md) · [키 이전·운영 절차](docs/ENDPOINT_KEY_MIGRATION.md) · [인프라·배포](infra/README.md)
- **실습 가이드:** [실행·설정 안내](docs/GETTING_STARTED.md) · [전송·재처리 실습](docs/SEND_ONCE.md) · [백엔드 구조](backend/README.md)
- **분리 학습 실험:** [Redis](experiments/redis/README.md) · [Kafka](experiments/kafka/README.md) · [Kubernetes](experiments/kubernetes/README.md)

---

## 명시적 한계

- 외부 HTTP는 at-least-once 전달이며 수신기 멱등성에 의존합니다(exactly-once 미보장).
- 현재 Azure 데모는 단일 Nginx 진입점·DB HA 비활성·SSH 터널 기반이며, 공개 HTTPS/도메인은 제외했습니다. 두 Azure VM에 보호키(`v1`) 공급 및 서명키 활성화(`enabled=true`, `cutover_enabled=true`)까지 완료했습니다([운영 절차](docs/ENDPOINT_KEY_MIGRATION.md)).

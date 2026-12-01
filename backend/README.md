# FlowHook 백엔드

Java21 / Spring Boot4.1.1 / Spring MVC / JPA / PostgreSQL17 / Flyway V1~V8.
실행·비밀번호 안내는 [시작 문서](../docs/GETTING_STARTED.md), 실제 검증은 [STATUS](../docs/STATUS.md)를 따른다.

## API

| API | 역할·인증 |
|---|---|
| GET /api/auth/csrf | 로그인 전도 CSRF token/headerName 반환 |
| POST /api/auth/login | URL 인코딩 username/password+CSRF, 세션 발급 |
| GET /api/auth/me · POST /api/auth/logout | 현재 사용자·세션 종료, 로그아웃은CSRF 필요 |
| GET/POST /api/projects · PATCH /api/projects/{id} | 소유 프로젝트 목록·생성·이름 변경 |
| GET/POST /api/projects/{p}/api-keys · DELETE /{keyId} | 접수 전용 키 발급·메타데이터·폐기 |
| GET/POST /api/projects/{p}/endpoints · PATCH /{id} | 대상 조회·등록·전체 수정(name,url,eventType,active) |
| POST /v1/events | Bearer API 키로 해당 프로젝트에 접수 |
| GET /api/projects/{p}/events · GET /{id} | 접수 이벤트 페이지·상세 |
| GET /api/projects/{p}/deliveries · GET /{id} | 전달 검색 페이지·이벤트/시도/재처리 상세 |
| POST /api/projects/{p}/deliveries/{id}/replays | DEAD 새 회차, 세션+CSRF+Idempotency-Key, {expectedVersion,reason} |
| POST /api/projects/{p}/deliveries/{id}/send | local/demo 전용 수동1회, 소유자·CSRF 필요 |
| GET /api/health | HTTP 생존 응답. DB 준비 상태와 다름 |
| GET /actuator/health/readiness · /liveness | DB 포함 준비 상태·DB 제외 생존 상태 |
| GET /actuator/metrics · /prometheus | 관리자 Basic 인증, 외부 공개 금지 |

관리 API는 세션과 소유권으로 보호한다. 변경은CSRF가 필요하다. 다른 소유자의 자원은404, 미인증401,CSRF403이다. API 키는 관리 API 접근 권한이 없다.

목록은 `{content,page,size,hasNext}`, page0부터,size1~100. 전달은 status/endpointId/외부eventId 필터를 지원한다. 상세의 eventId 숫자는 내부 이벤트PK이고 접수eventId 문자열과 다르다.

재처리는 같은 delivery ID·URL·payload·과거 이력을 유지하고 회차별5회 예산만 새로 시작한다. 누적attemptCount와 roundAttemptCount를 구분한다. 같은 키·입력 반복은200으로 최초 응답을 반환하고 신규202, 키 충돌/낡은version/비DEAD/중지 대상409다. URL 수정은 미래에 생성하는 전달에만 적용한다.

## 저장과 전송

일반 CRUD는 JPA Entity/Repository를 사용한다. JSONB 비교, 조건부 선점과 경합 제어는 native SQL/짧은 DB 트랜잭션을 사용한다. HTTP는 트랜잭션 밖이다.

접수와 대상별PENDING 저장은 원자적이다. 같은eventId/내용 재접수200, 새202, 다른내용409. 대상0으로 접수한 이벤트는 나중에 대상이 생겨도 전달을 추가하지 않는다. 새ID로 보낸다.

local/demo worker는 모든 프로젝트의 활성·허용된 목적지 후보를 배치10개씩 순차 처리한다. UUID/30초lease와 version으로 오래된 결과를 차단하고, 별도 복구tick이 만료시도를UNKNOWN으로 닫아 재예약/DEAD 처리한다. 재시도는 회차별최대5회, backoff5/10/20/40초와jitter,429 Retry-After상한10분이다.

일반 외부URL은 송신하지 않는다. local은 정확한127.0.0.1 데모주소, demo는내부receiver만 허용한다. 수신기는 HMAC-SHA256 원문서명·±300초를 확인하고 전달ID별 DB업무를한번만 저장한다. 중복 HTTP 가능성과 일반 외부업무의 exactly-once 보장은 별개다.

## 검증

`./scripts/backend.sh test receiverCheck assemble` — PostgreSQL 기반 JUnit162개, 실제 loopback 수신기 자체검사, 패키징.
실제격리 Compose 서명송신과25건부하, Redis/Kafka/kind 실험도 기록했다. 이 결과는 원격운영/대규모성능/HA 보장이 아니다.

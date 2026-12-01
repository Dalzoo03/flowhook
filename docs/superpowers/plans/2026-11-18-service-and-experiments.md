# 서비스 완성과 Redis·Kafka·Kubernetes 실험

사용자가 2026-11-18 승인한 범위: 상세 조회/검색→DEAD 재처리→로그인·프로젝트·API 키→최소 관리 화면→로컬 Docker/CD 준비/지표/부하 실험, Redis/Kafka/Kubernetes까지 포함한다. 실제 유료 서버/공개 배포는 미정이며 수행하지 않는다.

## 공통 결정

- 기존 Java21/SpringMVC/JPA/PostgreSQL/Flyway를 유지한다. 외부 HTTP는 DB 트랜잭션 밖,기존 서명/멱등/lease 동작을 유지한다.
- 관리 화면은 Spring에서 같은 origin의 정적 HTML/CSS/JS로 제공한다. 프론트 프레임워크 추가는 하지 않는다.
- 사전 계정 admin의 비밀번호는 명시한 FLOWHOOK_ADMIN_PASSWORD 또는 런타임 전용 .local/admin-password에 생성한다. 해시는 DB에 저장하며 키/비밀번호 원문은 로그/응답에 노출하지 않는다. 첫 로그인용 파일은 사용자가 직접 열 수 있도록 경로만 안내한다.
- 관리 API는 세션+CSRF,접수 /v1/events는 Authorization: Bearer API키만 허용한다. API 키는 발급 때만 원문 반환하고 SHA256 해시/일부 prefix를 저장한다. 다른 사용자의 프로젝트는404. 공개 회원가입은 없다.
- Flyway는 기존 프로젝트1/이벤트/이력을 보존해 admin 소유로 편입한다. 신규 프로젝트는 소유자별로 관리한다. 전체 user/project FK와 기존 데이터 보존을 검증한다.
- 재처리는 기존 delivery ID/URL/payload/attempt 이력을 보존하고 회차만 새로 시작한다. 누적 attempt_no는 계속 증가하고 회차별 최대5회를 적용한다. Idempotency-Key와 expectedVersion 필수,요청자/사유/시각/원래 결과 저장.
- 실험용 인프라는 별도 컨테이너/DB/namespace/kubeconfig를 사용한다. 사용자 컨테이너/인증 파일을 읽거나 제거하지 않는다. 각 실험 후 임시 자원을 정리한다.
- 커밋/푸시는 별도 요청 없이는 하지 않는다.

## API 계약(관리 화면 공유)

응답 오류는 code/message/traceId,세션 인증 없음401,CSRF403,타 소유자404,충돌409다.
- GET /api/auth/csrf → {token,headerName},로그인 전도 허용.
- POST /api/auth/login → application/x-www-form-urlencoded username/password + CSRF,성공200,실패401.
- GET /api/auth/me → {username}; POST /api/auth/logout + CSRF →200.
- GET /api/projects → [{id,name}]; POST {name} →201{id,name}; PATCH /api/projects/{id} {name} →200.
- GET /api/projects/{id}/api-keys → [{id,name,prefix,createdAt,revokedAt}]; POST {name} →201{...metadata,key}; DELETE /{keyId} →204.
- endpoints GET/POST 기존 경로/형식 유지. PATCH /api/projects/{p}/endpoints/{id} {name,url,eventType,active} →200. 향후 delivery만 새 URL 적용.
- GET /api/projects/{p}/events?page=0&size=20 → {content:[{id,eventId,type,matchedDeliveryCount,receivedAt}],page,size,hasNext}; GET /events/{id} → 이벤트 원본/대상별 전달.
- GET /api/projects/{p}/deliveries?page=0&size=20&status=DEAD&endpointId=...&eventId=외부ID → {content:[{id,eventId,endpointId,targetUrl,status,outcome,httpStatus,durationMs,attemptCount,nextAttemptAt,leaseExpiresAt,recoveryReason,currentRound,roundAttemptCount,version}],page,size,hasNext}.
- GET /api/projects/{p}/deliveries/{id} → {delivery,event,attempts,replays}. 원본 JSON과 바이너리 응답의 Base64, 회차별 시도와 재처리 감사 이력을 제공한다.
- POST /api/projects/{p}/deliveries/{id}/replays: Idempotency-Key 헤더와 {expectedVersion,reason}. 신규202, 같은 키·입력200, 키 충돌/오래된 version/비DEAD/중지 대상409.
- POST /v1/events: API 키에 연결된 프로젝트로 접수하며 기존200/202/409 계약을 유지한다.
- health와 probes는 공개, metrics/prometheus는 관리자 Basic 인증으로 분리한다.

## 구현 순서와 검증

1. 로그인·소유권·프로젝트·API 키와 PostgreSQL 세션을 구현한다.
2. 이벤트/전달 검색·상세·회차 재처리와 다중 프로젝트 worker를 구현한다.
3. 같은 출처의 관리 화면을 연결한다. 본문은 textContent로 표시하며 비밀값을 브라우저 저장소에 보관하지 않는다.
4. 격리 Compose에서 앱/수신기/DB의 실제 서명 전송을 검증하고 수동 이미지 게시·배포 준비를 작성한다.
5. Actuator 지표와 작은 합성 부하를 관측한다. 지표 관측과 DB 확정 상태를 구분한다.
6. Redis에서 프로세스별 메모리 제한과 공유 카운터, 장애 시 보류를 비교한다.
7. Kafka에서 주문/outbox 원자성, 게시 중복, 소비자 재시작·offset과 DB 멱등성을 비교한다.
8. 별도 kind 클러스터에서 app2개, probe, DB 장애, Pod 복구와 rollout/undo를 확인한다.

기존147개 테스트의 성공/실패 계약은 인증·페이지 등 의도한 변경에만 맞춰 갱신한다. 소유권/CSRF/키 폐기/경합 재처리/회차 예산/마이그레이션 보존을 실제 PostgreSQL로 검증한다. 완료 근거는 STATUS와 progress 기록에 실제 결과로 남긴다. 준비한 CD나 미정인 공개 배포를 실행 완료로 기록하지 않는다.

# FlowHook 실행·설정 안내

2026-11-18 현재 안내. 과거 단계별 상태는 progress 기록에서 확인한다.

## 호스트 Java로 실행

1. Docker Desktop을 켜고 기존 `.env`의 PostgreSQL 설정을 유지한다. 없다면 `.env.example`을 복사해 로컬 값을 직접 지정한다.
2. 루트에서 `docker compose --profile db up -d postgres`를 실행한다. 호스트 포트 기본5433, 컨테이너 내부5432, DB/사용자 flowhook이다.
3. `./scripts/receiver.sh`로 별도 Java 데모 수신기를 실행한다.
4. 다른 터미널에서 `SPRING_PROFILES_ACTIVE=local ./scripts/backend.sh`를 실행한다. IntelliJ는 Active profiles에 local을 넣는다.
5. http://localhost:8080/ 에서 admin으로 로그인한다. 첫 비밀번호는 명시한 FLOWHOOK_ADMIN_PASSWORD 또는 루트 `.local/admin-password` 파일에서 직접 확인한다. 기존 활성 계정은 재시작 때 초기화하지 않는다.

Spring은 application.yaml의 optional config import로 `.env`를 읽는다. Compose도 별도로 `.env`를 읽는다. `application-local.yaml`은 기본 YAML에 덮어써 로컬 수신기와 worker를 켠다. 코드 수정 후 앱을 재시작한다. 종료는 각 터미널에서 Ctrl+C다.

기존 구버전 앱/worker를 먼저 모두 중지한다. Flyway V6은 기존 프로젝트를 admin 소유로 편입하고 인증/세션 테이블을 추가한다. V7은 재처리 회차와 감사 이력을 추가한다. Hibernate는 validate로 확인하며 임의로 테이블을 만들거나 지우지 않는다. 사용자 DB의 적용은 다음 새 앱 시작 시 수행한다.

## 로그인과 이벤트 접수는 다르다

관리 화면과 관리 API는 세션 쿠키+CSRF를 사용한다. `/api/auth/csrf`에서 토큰을 받고 로그인/변경 요청에 반환된 headerName과 token을 넣는다. 관리 화면은 이를 처리한다.

`/v1/events`는 세션을 사용하지 않는다. 선택한 프로젝트에서 발급한 API 키를 Bearer 헤더로 보낸다. 키는 발급 때 한 번만 표시하며 DB에는 해시만 저장한다. 폐기하면 접수가401이 된다. 다른 프로젝트의 관리·조회는404다. 공개 회원가입 화면은 없다.

Swagger는 콘솔에 로그인한 **같은 origin**에서 `/swagger-ui/index.html`을 연다. localhost와127.0.0.1은 다른 origin이므로 섞지 않는다. 관리 변경은 CSRF를 처리하는 콘솔을 사용한다. 이벤트 입력과 결과 확인은 [실습](SEND_ONCE.md)을 따른다.

## 파일 지도

- backend/src/main/java/dev/flowhook/auth: 인증, 소유권, API 키, 초기 관리자.
- projects/endpoints/events: 프로젝트·목적지·이벤트 접수와 조회.
- deliveries: 선점 트랜잭션 → 외부 HTTP → 결과 트랜잭션, 재시도/lease/회차 재처리.
- resources/static: Spring이 제공하는 관리 화면. 별도 프론트 빌드가 없다.
- resources/db/migration: public V1~V8. 수신자는 별도 demo_receiver 스키마를 사용한다.
- observability: 송신 counter/timer와 DB 상태 gauge.
- demo/receiver: 독립 Java HTTP 수신기, 서명·중복 업무 방지.
- experiments: Redis/Kafka/kind 실험. 서비스 기본 실행에 필요하지 않다.

## 전체를 컨테이너로 실행

기존 호스트 앱/수신기를 중지하고 `docker compose --profile app up --build -d app`을 실행한다. 기존 Compose 프로젝트의 DB 볼륨을 재사용하므로 새 실험은 별도 프로젝트 이름과 빈 포트를 사용한다. `down -v`는 DB를 삭제하므로 기존 환경에서 실행하지 않는다.

컨테이너 demo 앱은 receiver 서비스로 송신하고 수신기를 호스트에 노출하지 않는다. 두 컨테이너는 비공개 서명 볼륨을 공유한다. 관리자 자동 생성 파일은 app의 `/app/.local/admin-password`다. 비밀번호/키를 도구 출력이나 문서에 복사하지 않는다. [상세](../infra/README.md).

## 검증과 학습

`./scripts/backend.sh test receiverCheck assemble`은 별도 Testcontainers PostgreSQL을 사용한다. 같은 작업 폴더에서 Gradle test를 동시에 실행하면 결과 파일이 충돌하므로 순차 실행한다. 최종162개·수신기 검사·빌드가 통과했다.

다음 학습은 로그인→API 키→이벤트 접수→전달 상세를 직접 따라가고, 500으로 DEAD가 된 작업의 version/회차/누적 횟수가 재처리 때 어떻게 달라지는지 설명하는 것이다. Redis/Kafka/Kubernetes는 각각의 README와 관측 기록을 읽은 뒤 하나씩 재실행한다.

pi는 `/fh-task`, 검증 `flowhook_verify` 또는 `/fh-check`, 현황 `/fh-status`를 사용한다. 이번 작업에서 개인 계정·모델·인증 설정과 pi 실행은 변경하거나 확인하지 않았다.

# FlowHook

이벤트를 받아 목적지별로 전달하고, 실패를 재시도·조회·복구하는 Java/Spring 백엔드 학습 프로젝트.

현재는 **관리 화면·로그인·프로젝트/API 키·이벤트 접수·자동 전달·상세 검색·DEAD 재처리**를 구현했다. PostgreSQL에 작업·시도·복구 이력을 보존하고, 데모 수신기는 HMAC 서명과 DB 멱등 처리를 수행한다. Redis/Kafka/Kubernetes는 본체와 분리한 학습 실험이다.

## 실행

Docker Desktop과 기존 PostgreSQL 설정을 준비한 뒤 프로젝트 루트에서:

```bash
docker compose --profile db up -d postgres
./scripts/receiver.sh
```

다른 터미널에서:

```bash
SPRING_PROFILES_ACTIVE=local ./scripts/backend.sh
```

기존 구버전 앱은 먼저 종료한다. 새 앱이 Flyway V6/V7을 적용한다. 기존 프로젝트와 데이터는 admin 소유로 보존된다.
브라우저에서 http://localhost:8080/ 를 연다. 아이디는 `admin`, 첫 비밀번호는 직접 지정한 `FLOWHOOK_ADMIN_PASSWORD` 또는 프로젝트의 비공개 `.local/admin-password` 파일에서 직접 확인한다. 파일·키 내용은 Git에 올리지 않는다. 이미 활성화한 계정의 비밀번호는 재시작으로 바뀌지 않는다.

관리 화면에서 전달 대상을 확인하고 API 키를 발급한다. **이벤트 접수에는 로그인 세션 대신 `Authorization: Bearer <API키>`가 필요하다.** 원문 키는 발급 때만 표시한다.

## 확인한 것

| 구성 | 구현·검증 |
|---|---|
| Java21 / Spring MVC / JPA / PostgreSQL / Flyway V1~V8 | 기존 데이터·이력 보존, Hibernate 스키마 검증 |
| 인증 | 세션+CSRF, 프로젝트 소유권, 접수 전용 API 키·폐기 |
| 전달 | 고정 URL·본문, 회차별 최대5회, lease 복구, 명시적 DEAD 재처리 |
| 관리 화면 | 프로젝트·대상·키·이벤트·전달·상세·재처리 |
| 테스트 | 최신 로컬 전체 JUnit167개(040), 이후 GitHub 새 runner 검증 성공(042) |
| Docker | 앱/수신기 비root 실행, 격리 Compose에서 서명 송신 성공 |
| 지표·작은 부하 | 25건 접수202·SUCCEEDED, 성공 counter 증가25 |
| Redis / Kafka / Kubernetes | 실제 격리 실험과 관측 결과 기록 |
| CI / CD | GitHub 테스트→ECR 게시→Azure 앱VM2대 자동 배포 실제 성공(042) |

일반 외부 URL 송신·공개 회원가입·endpoint별 서명키 관리·운영 HA는 아직 지원하지 않는다. local은 `127.0.0.1`, Compose demo는 내부 `receiver`만 송신한다.

## 문서

- [진행 현황과 검증 근거](docs/STATUS.md)
- [원래 목표 대비 전체 정리](docs/PROJECT_REVIEW.md)
- [실행·설정 설명](docs/GETTING_STARTED.md)
- [자동 전송·재처리 실습](docs/SEND_ONCE.md)
- [백엔드 API·구조](backend/README.md)
- [컨테이너·CD 준비](infra/README.md)
- [Redis](experiments/redis/README.md) · [Kafka](experiments/kafka/README.md) · [Kubernetes](experiments/kubernetes/README.md)
- [기획·명세·학습 로드맵](docs/README.md) · [pi 하네스](docs/PI_HARNESS.md)

2026-12-01 기준 핵심 서비스와 제한된 Azure 배포를 검증했다. 공개 HTTPS 및 원래 명세 전체 인수 완료는 아직이다. [원래 목표 대비 현황과 다음 순서](docs/PROJECT_REVIEW.md)를 참고한다.

개발 통합·Azure 실습 배포 브랜치는 `dev`, 검증 버전 보관은 `main`이다. [브랜치 운영](docs/BRANCH_WORKFLOW.md).

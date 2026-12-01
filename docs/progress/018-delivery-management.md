# 018 — 이벤트·전달 조회와 DEAD 재처리

기록일: 2026-11-18. 승인 범위: 서비스 완성 계획의 조회·재처리 단계.

## 구현

- 일반 프로필에서도 소유자의 이벤트/전달 페이지와 상세를 조회한다. 전달은 상태·endpoint·외부 eventId를 조합해 필터링하며 최신 내부 ID 순으로 정렬한다. page≥0, size 1~100을 검증한다.
- 상세는 고정 payload/실제 URL과 현재 endpoint URL·활성 상태, 원본 이벤트, 전체 attempt(누적·회차 번호/UNKNOWN/잘림/바이너리 본문의 Base64), 재처리 요청자·사유·시각을 함께 제공한다. 내부 lease token은 반환하지 않는다.
- Flyway V7은 기존 데이터를 보존하고 current_round/round_start_attempt/version, attempt의 회차 번호와 재처리 감사 이력을 추가한다.
- 재처리는 같은 delivery·event·URL·payload와 누적 attempt_no를 유지한다. 새 회차는 PENDING이며 회차별 5회 예산을 다시 갖는다. 선점·완료·만료 회수·재처리는 version을 증가시킨다.
- delivery와 endpoint를 짧게 잠근 뒤 저장된 요청 키를 먼저 조회한다. 같은 키+같은 입력은 최초 응답을 200으로 반환하며 현재 상태·version 검사보다 우선한다. 다른 입력은 REPLAY_KEY_CONFLICT, 오래된 version은 STALE_VERSION, 비DEAD/중지 목적지는 REPLAY_NOT_ALLOWED(409)다. 신규 요청은 202다.
- worker의 프로젝트1 제한을 제거하고 후보의 projectId로 전송한다. 허용 URL 제한·HTTP의 트랜잭션 분리·UUID lease·늦은 결과 차단은 유지한다.

## 검증

- `./scripts/backend.sh compileJava`: 성공.
- 추가 테스트: 페이지/필터/크기·상태 검증, raw JSON·Base64·과거/현재 URL·감사 이력, 소유자404, 멱등 요청과 다른 키 동시 재처리, 회차 예산5회·누적10회·UNKNOWN 회수.
- 기존 전송/worker 테스트는 인증 공통 설정과 페이지 응답 계약, 여러 프로젝트 처리 계약에 맞춰 변경했다.
- `./scripts/backend.sh test --tests 'dev.flowhook.deliveries.*'`는 다른 Gradle test와 결과 디렉터리가 겹쳐 `in-progress-results-generic.bin` 파일 누락으로 종료했다. 이 실행을 통과로 보고하지 않는다. 상위 작업에서 전체 테스트를 순차 재실행해 결과를 기록한다.
- V5→V7 별도 마이그레이션 테스트를 작성해 기존 DEAD/5회 이력·바이너리 응답·고정 URL/payload 보존과 초기 회차/version을 확인하도록 했다. 실제 최종 실행 결과는 상위 통합 검증 기록을 따른다.

## 학습·제한·다음 작업

누적 시도 횟수와 회차 예산을 분리해야 과거 이력을 보존하면서 재처리 예산을 새로 줄 수 있다. version은 화면이 본 상태의 신선도를 검증하고, 요청 키는 같은 요청의 결과를 재사용한다. 두 기능은 대체 관계가 아니다.

작은 실습: DEAD 상세의 version을 복사해 두 키로 재처리하고, 첫 요청만 202인지 확인한 뒤 첫 키를 반복해 원래 roundNo/version이 200으로 반환되는지 비교한다.

과거 URL을 변경된 URL로 다시 보내는 기능은 없다. 전송은 정규 로컬 수신기 URL만 지원한다. 여러 쿼리를 통한 상세 조회는 읽기 트랜잭션이지만 상태 변경과 완전한 시점 스냅샷까지 보장하지 않는다. 다음 작업은 전체 인증·관리 화면과 통합 검증이다. 커밋·푸시는 수행하지 않았다.

## 후속 통합 검증 — 2026-11-18

Gradle 검증을 순차 실행해 전체 JUnit162개(실패·오류·스킵0), receiverCheck, assemble 성공을 확인했다. 위의 최초 출력 파일 충돌은 당시 실패로 보존한다. DeliveryManagementTest6개와 DeliveryReplayMigrationTest1개도 포함된다. 실제 브라우저에서 DEAD/누적2회/version4를 재처리해 PENDING/새회차2/회차시도0/version5와 기존 두 시도·사유 감사 이력 보존을 확인했다.

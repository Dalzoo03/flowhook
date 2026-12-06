# 049 — A2 고정 키 참조 송신

2026-12-05(KST). 사용자 요청 “A2 시작”. STATUS/048/설계/계획 A2와 EventRepository, DeliveryTransactions/Service/Sender/Worker, RetryPolicy, API/metrics/health 및 테스트·migration 호출자를 확인했다. 현재 dev의 기존 미커밋 A1·문서를 보존하고 같은 작업 폴더에서 진행했다. 별도 브랜치·인증 설정·원격 자원은 변경하지 않았다.

## 변경 전 기준·실패 원인

기존 접수 INSERT에는 key ID가 없고 sender는 공통키만 사용했다. RED 테스트는 접수 고정 키 누락, 개별 키 헤더/서명 부재, 보호키 누락 시 선점 차단 부재, 손상된 암호문 설정 오류 처리 부재를 확인했다. [최초 실행](../experiments/a2-signing/red.txt)은 Docker daemon 중지로 초기화 단계에서 실패했으므로 기능 RED로 보지 않는다. 로컬 Docker.app을 시작한 뒤 [기능 RED](../experiments/a2-signing/red-functional.txt)와 [XML](../experiments/a2-signing/red-xml/)을 확보했다. 외부/사용자 DB를 초기화하지 않고 Testcontainers 격리 DB만 사용했다.

## 선택·트레이드오프·책임

- 기존 NULL key ID만 legacy로 처리한다. 복호화 실패 시 공통키 fallback은 없다. 실제 키 발급은 계속 닫혀 있고 B에서 구현한다.
- 새 추상화/암호 의존성 없이 기존 SigningKeyCipher/JCA와 JdbcClient를 사용했다. 매 선점 전 참조된 보호키의 파일과 검증값을 조회하므로 캐시보다 추가 DB/파일 I/O 비용이 있다. 성능은 미측정이며 무중단 키 변경·관측 성능을 주장하지 않는다.
- 보호키 directory 설정은 `flowhook.delivery.protection-key-directory` 또는 `FLOWHOOK_PROTECTION_KEY_DIRECTORY`. `<protectionKeyId>.key` 파일은 Base64 32바이트, POSIX 600/400이며 final symlink·잘못된 ID/길이/권한을 거절한다. 자동 파일 생성은 없다. 실제 운영 파일은 읽지 않았다.
- 보호키는 반드시 무작위 고엔트로피 값이어야 한다. DB의 signing_protection_keys에는 ID별 SHA-256 검증값만 저장한다. 검증값은 키 암호화/키 원문이 아니고, 낮은 엔트로피 비밀번호를 보호키로 쓰면 안 된다. 운영자/B 등록 경로가 올바른 검증값을 사전 등록해야 한다. 현재 파일로 DB 검증값을 자동 덮어쓰지 않는다.
- 계획 A2의 nonce 중복 재암호화는 이번에 저장 writer가 없으므로 구현하지 않았다. 발급 writer가 생기는 B에서 DB UNIQUE 실패 시 최대 3회 재암호화하도록 한다. A1 제약은 유지한다. 이 판단은 범위를 좁히며 미구현을 완료로 표시하지 않는다.

## 구현

- EventRepository의 같은 INSERT SELECT에서 current_signing_key_id를 delivery에 고정한다. 중복 접수·재시도·수동 재처리는 참조를 변경하지 않는다.
- Claim/Reserved에 endpoint ID와 nullable key ID를 담고, 기존 finish/lease 토큰 보호를 유지한다.
- DeliverySigningKeys는 readiness와 claim 직전 노드 설정을 검사하고, claim 커밋 후 짧은 DB 조회로 암호문을 가져온 뒤 AAD를 구성해 복호화한다. 외부 HTTP는 기존 NEVER 트랜잭션 경계 밖이다.
- 신규 참조는 X-FlowHook-Key-Id 헤더를 추가하고 v1 HMAC 규약은 유지한다. legacy는 이전 헤더 그대로다.
- 행의 암호문 인증 실패/참조 행 없음은 HTTP 없이 KEY_UNAVAILABLE→DEAD. 노드의 누락/불일치는 claim 이전 503과 readiness OUT_OF_SERVICE이며 선점 이후 설정이 바뀌면 HTTP/DEAD 대신 기존 lease 복구 경로로 남긴다.
- V10은 기존 결과값을 모두 보존하면서 KEY_UNAVAILABLE 제약을 확장하고 보호키 검증값 registry를 추가한다. V1~V9는 변경하지 않았다. metrics의 고정 결과 태그도 확장했다. 기존 migration 테스트 수·버전 기대값만 추가 migration에 맞췄다.

## 검증 중 발견·수정

첫 표적 실행은 새 테스트의 중복 접수 응답 기대값을 기존 계약 200 대신 202로 적어 실패했다. 제품·명세를 바꾸지 않고 테스트 입력 계약을 바로잡았다. 원본 [표적 출력](../experiments/a2-signing/green-targeted.txt)·[XML](../experiments/a2-signing/first-targeted-xml/)을 보존한다.

초기 전체 회귀는 성공했지만 독립 코드 리뷰에서 정상 길이의 다른 보호키가 preclaim 검사를 통과해 정상 전달을 DEAD로 만드는 P1을 발견했다. [추가 RED](../experiments/a2-signing/red-wrong-protection-key.txt)·[실패 XML](../experiments/a2-signing/red-wrong-protection-key.xml)의 기대 503/실제 200으로 재현했다. 파일 SHA-256과 DB registry를 선점 전/서명 전 비교하도록 수정했고, [보완 표적 검증](../experiments/a2-signing/green-review-fix.txt)이 성공했다. 보완 전 [전체 출력](../experiments/a2-signing/full-suite.txt)·[XML](../experiments/a2-signing/pre-review-xml/)도 보존한다. 단순한 회귀 PASS가 리뷰를 대체하지 않는 사례다.

재리뷰에서 A2 범위 추가 수정 필요 사항 없음. 리뷰어는 테스트를 직접 실행하지 않았고 실제 VM/수신기는 검토 범위가 아니다. 최종 실행 결과는 아래에 덧붙인다.

## 학습·다음·제한

고정 키 참조와 현재 endpoint 키의 구분, 보호키 오배포와 개별 암호문 손상의 구분, AES-GCM AAD와 고엔트로피 키 검증값, 선점·HTTP·lease 복구 경계를 다뤘다. 작은 과제: 테스트의 master.key를 다른 32바이트로 바꿨을 때 PENDING과 attempt 수가 그대로여야 하는 이유를 설명해 보기.

다음은 A3 receiver의 key ID별 검증과 앱 전용 보호키 마운트/rollback 호환 준비다. 새 키 헤더를 기존 receiver가 아직 해석하지 못하므로 운영 endpoint에 신규 키 참조를 직접 넣으면 안 된다. 키 발급 UI/API·최초 비활성 생성·기존 endpoint 전환·실제 두 VM 보호키 공급·원격 검증·배포는 미실시다. 보호키 검증값 등록/백업·운영 권한은 후속 B/A3에서 절차화한다. 커밋/푸시/배포하지 않는다. pi 전용 하네스 도구는 현재 세션에 없어 backend.sh로 직접 검증하며 하네스 PASS로 표현하지 않는다.

## 최종 실제 검증 결과

`./scripts/backend.sh test receiverCheck assemble` exit 0 / BUILD SUCCESSFUL. JUnit **179 tests / 0 failures / 0 errors / 0 skipped**, test task 새 실행. receiverCheck 실제 loopback 성공, bootJar/jar 및 assemble 성공. Gradle 출력 1m53s는 빌드 실행 시간으로 제품 성능 지표가 아니다. [원본 출력](../experiments/a2-signing/final-suite.txt), [최종 XML](../experiments/a2-signing/final-xml/), [suite별 시각·조건·집계 및 이전 실패/성공 요약](../experiments/a2-signing/summary.json)에 보존했다. 최종 추가 검사에는 올바른 파일이 있어도 registry가 없을 때 선점 차단되는 경우도 포함했다.

두 endpoint 키의 상호 검증 거절, 다른 송신기 인스턴스의 고정 키 재시도, 수동 재처리의 키 유지, 신규 접수/중복 접수의 고정 참조, legacy 헤더 유지, 보호키 누락/잘못된 값/권한/Base64/symlink/ID/설정 누락 및 readiness, 손상된 암호문 HTTP 없음/DEAD가 검증됐다. 실제 두 VM 또는 기존 receiver의 신규 key ID 지원을 검증한 것은 아니다. 기존 전송 트랜잭션/lease·소유권/데이터 보존 회귀도 전체 suite에 포함된다.

`git diff --check` 성공. A2 체크 항목만 완료 표시했다. 보호키 ID는 다른 원문으로 재사용하지 않으며 회전 시 새 ID/검증값을 등록해야 한다. A3 전 운영 신규 키 활성화는 금지한다. AI 구현·로컬 자동 검증 완료와 사용자 이해/운영 이전 완료를 구분한다.

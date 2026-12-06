# Endpoint별 서명키 설계 초안

2026-12-03. 사용자 요청에 따른 설계 제안이며 구현·배포 승인이나 검증 완료가 아니다. F-03/F-05, PRD OQ-002를 구체화한다.

## 목적과 현재 기준

수신 대상마다 독립된 HMAC 키를 발급하고 보호 저장한다. 기존 전달의 ID/payload/URL/재시도 이력과 두 앱의 작업 분담을 유지한다. 현재 LocalWebhookSender는 시작 시 LocalWebhookKey로 공통 파일 키를 읽으며 ReceiverDatabase도 같은 방식이다. Azure compose의 app/receiver는 VM 내부 signing-data 볼륨을 공유한다. 이 볼륨은 VM 사이 공유 저장소가 아니다. 두 VM 키가 현재 같은지는 이번에 읽거나 확인하지 않았다. 배포 전 비밀 원문 없는 교차 검증이 선행 조건이다.

## 암호와 학습 연결

- endpoint HMAC 키: SecureRandom으로 생성한 독립 32바이트. 현 HmacSHA256 및 v1의 timestamp/delivery ID/body 입력·헤더는 유지한다. HMAC은 기밀성이나 송신자의 부인 방지를 제공하지 않는다. 수신자도 같은 키를 알기 때문에 서명 생성이 가능하다.
- DB 보호: Java 표준 JCA AES/GCM/NoPadding, AES-256 보호키, 매 암호화마다 새로운 12바이트 nonce, 128비트 인증 태그를 제안한다. 같은 보호키에서 nonce 재사용을 금지한다. CSPRNG로 생성하되 충돌을 DB UNIQUE(protection_key_id, nonce)로 거절하고 새 nonce로 재암호화한다.
- AAD: 고정 형식 `flowhook:endpoint-key:v1:<projectId>:<endpointId>:<keyId>:<protectionKeyId>`의 UTF-8. 모두 서버가 결정한 식별자를 사용한다. 다른 행으로 암호문을 옮기거나 식별자를 바꾸면 인증 검증이 실패하도록 한다.
- DB에는 암호문+태그, nonce, 보호키 식별자만 저장한다. 보호키 원문은 DB·Git·이미지·CI 산출물에 넣지 않는다. 앱 전용 owner-only 파일을 읽기 전용 마운트한다. receiver는 별도 키 디렉터리만 사용하고 보호키 파일 접근 권한을 갖지 않는다.
- 두 앱에 동일한 보호키 묶음을 별도 안전 경로로 공급한다. 앱이 각자 자동 생성하면 안 된다. 보호키 누락·형식 오류는 worker 기동/준비 상태에서 차단하고, 키 파일을 새 값으로 자동 복구하지 않는다.
- API 키의 해시 저장과 달리, HMAC 송신키는 송신 시 원문이 필요해 복호화 가능 저장이 필요하다. AES는 저장 시 보호, HMAC은 메시지 인증, HTTPS는 전송 구간 보호라는 서로 다른 역할이다.

## 최소 데이터·API 계약

가산 migration으로 endpoint_signing_keys(id, endpoint_id, protection_key_id, nonce, ciphertext, created_at)를 추가한다. id는 추측 불가능한 UUID이며 비밀은 아니다. endpoint 소유 관계와 UNIQUE/FK를 강제한다. endpoints.current_signing_key_id와 deliveries.signing_key_id는 초기 NULL 허용이다. NULL은 명시적인 legacy 의미이며 복호화 실패와 구분한다.

신규 endpoint 생성 트랜잭션에서 endpoint·키 행·현재 키 참조를 함께 저장한다. 실패하면 전부 rollback한다. 소유권·CSRF는 기존 EndpointService/Controller 경계를 유지한다. 생성 응답에만 Base64 원문을 별도 필드로 제공하고 Cache-Control: no-store를 설정한다. 목록·상세·오류·로그·metrics·객체 toString에는 비밀을 넣지 않는다. 응답을 잃어버리면 재조회하지 않고 새 키 발급/수신자 재등록 절차가 필요하다고 안내한다.

이벤트 접수 시 endpoint의 현재 key ID를 delivery에 고정한다. 재시도·수동 재처리는 같은 key ID를 유지한다. URL 변경은 과거 delivery나 그 키를 바꾸지 않는다. 기존 delivery는 NULL 유지, endpoint를 전환한 이후 새 delivery만 새 key ID를 사용한다. key 행은 과거 delivery가 참조하는 동안 삭제하지 않는다.

claim은 고정 key ID와 endpoint 식별자를 반환한다. claim 커밋 후 필요한 암호문을 짧은 DB 조회로 읽고, 트랜잭션 종료 후 복호화·서명·HTTP 요청을 수행한다. 기존 lease/finish 보호를 유지한다. DB 오류는 worker의 기존 복구 경로로 보내며 legacy로 대체하지 않는다. 특정 키의 누락/인증 태그 오류/알 수 없는 보호키는 HTTP 요청 없이 KEY_UNAVAILABLE 설정 오류와 DEAD로 기록하고 키 원문·암호 예외 상세는 노출하지 않는다. 전체 보호키 설정 오류와 행 하나 손상은 구분한다.

## 수신 계약

신규 키 전달에 X-FlowHook-Key-Id를 추가한다. 수신기는 사전 등록한 key ID→그 수신 endpoint의 키에서 하나만 선택하고 기존 v1 HMAC을 검증한다. 헤더는 비밀이 아니며 등록 범위를 벗어난 ID·중복 헤더·잘못된 형식은 거절한다. ID 헤더 자체는 현 v1 서명 입력에 없으므로 인증된 메타데이터로 쓰지 않는다. 다른 키로 ID를 바꾸면 HMAC 검증이 실패한다.

legacy 전달은 기존 헤더 형식을 그대로 유지한다. 헤더 없는 요청은 사전에 지정한 legacy 대상에서만 기존 키로 검증한다. 알 수 없는 ID나 신규 키 검증 실패에 legacy 키를 시도하지 않는다. 두 receiver 인스턴스 모두 동일한 목적지를 처리할 수 있다면 두 곳에 같은 허용 키 묶음을 먼저 설치한다. 관리 API를 통해 키를 receiver에 자동 전송하거나 app DB 전체 키를 공유하지 않는다.

## 단계별 이전과 되돌리기

1. **사전 확인:** 기존 DB/볼륨 백업과 복구 경로 확보. 두 앱 및 두 수신기가 동일 legacy 서명을 검증하는지 키를 출력하지 않는 challenge/HMAC 비교로 확인한다. 다르면 이전 중단·원인 확인. 두 앱에 같은 보호키와 key ID를 공급하고 별도 백업한다. 배포 담당자는 사용자이며 자동 설정 변경은 하지 않는다.
2. **호환 버전 A:** 가산 스키마, legacy/new 읽기, 고정 참조 저장, receiver key ID 지원을 도입하되 신규 키 발급/전환은 닫는다. 초기 NULL을 유지하므로 구버전 앱과 섞여도 기존 동작이다. receiver 두 곳과 앱 두 곳을 순차 갱신하고 준비 상태·legacy 전달·lease 회수를 확인한다. old worker가 남아 있는 동안 신규 key ID delivery를 만들면 안 된다.
3. **활성화 버전 B:** 두 앱 모두 A임을 확인한 뒤 DB의 공통 활성화 상태로 신규 발급을 연다. VM별 설정만으로 전환 시점이 갈리지 않게 한다. 신규 endpoint부터 개별 키를 발급하며 소유자가 수신기에 등록한 뒤 활성화하도록 최초 inactive로 생성한다. 사용자가 2026-12-03에 ① 키 등록 후 활성화를 선택했다. 신규 endpoint 최초 inactive는 확정한 설계 결정이며 구현 시 명세/API/UI에 함께 반영한다. 기존 endpoint 활성 상태는 변경하지 않는다.
4. **기존 endpoint 전환:** 자동 일괄 회전하지 않는다. 소유자가 명시적으로 키를 발급받아 두 수신기에 등록하고 확인한 뒤 해당 endpoint 현재 키 참조를 원자적으로 전환한다. 이 작업은 별도 소규모 작업으로 구현한다. 전환 이전/경쟁 접수는 DB 잠금 순서로 직렬화해 저장된 참조 기준을 결정한다. 기존 delivery의 NULL은 바꾸지 않는다. 잠깐의 endpoint 중지는 신규 대상 누락을 만들 수 있어 이전 수단으로 사용하지 않는다.
5. **호환 모드 유지:** legacy DEAD 작업도 수동 재처리될 수 있으므로 단순히 대기 작업이 없다는 이유로 기존 키를 폐기하지 않는다. 이력 보관 기간과 재처리 가능 기간에 맞춰 보유한다. 기존 endpoint가 모두 전환돼야 전체 endpoint 분리가 완료된 것이다.

B 문제 발생 시 신규 발급/전환을 닫고 **A로만** 되돌린다. 새 키 참조가 생긴 뒤 원래 legacy 전용 버전으로 rollback하면 잘못된 서명을 보내므로 배포 도구의 rollback 하한을 A로 제한한다. DB 열/키/legacy 파일은 rollback 때 삭제하지 않는다. A 이전으로 복귀가 꼭 필요하면 worker를 중지하고 신규 전달을 보존한 별도 복구 계획이 필요하며 무중단을 약속하지 않는다.

## 위협·대안·운영 책임

DB 덤프만 유출된 경우 키 원문을 보호하는 것이 목표다. 앱 VM 또는 DB+보호키 동시 탈취는 이 설계로 막을 수 없다. 기존 공유키를 아는 receiver는 legacy 대상 위조가 가능하며 완전 전환 전까지 이 위험은 남는다. TLS·소유권·로그 검사는 별도로 필요하다.

대안은 이론 비교이며 실측하지 않았다. 평문 DB 저장은 DB 유출 시 전체 키 노출로 제외한다. 해시 저장은 송신 불가로 제외한다. Azure Key Vault 원격 암복호화는 접근 통제·감사 장점이 있으나 권한·가용성·비용·호출 경계가 추가돼 이번 최소 설계에서는 보류한다. 현재 제안은 외부 의존 없이 JCA와 파일 보호키를 사용하고, 앱 호스트 침해 방어 또는 운영 규모가 커질 때 Key Vault를 재검토한다.

보호키 백업·권한·두 VM 배포·receiver 키 등록·유출 대응은 운영자 책임이다. DB와 보호키 백업은 분리 보관하며 함께 복구하는 격리 실습이 필요하다. 보호키 분실은 DB 백업만으로 복구되지 않는다. 보호키 회전은 새 key ID 추가→재암호화→두 앱 검증→옛 참조 제거 확인 순이며 별도 작업이다. HMAC 키 유출은 저장 암호화만 바꿔 해결되지 않는다. 해당 endpoint를 비활성화하고 새 키 등록·전환한 뒤 옛 키 delivery를 중지/실패 처리할지 운영자가 결정한다. 예전 키로 자동 재전송하거나 새 키로 몰래 치환하지 않는다.

## 영향 범위와 구현 전 검증 계획

Endpoint 생성 응답/UI, EndpointService/Entity/Repository, Event 접수 delivery INSERT, DeliveryTransactions Claim, DeliveryService/LocalWebhookSender, RetryPolicy/오류 표시, Receiver/ReceiverDatabase, Flyway, compose 로컬·Azure, 배포 rollback 도구·스모크·키 백업 안내, 관련 테스트/fixtures가 대상이다. LocalWebhookKey는 BootstrapAccount도 사용하므로 공용 파일 로더를 전면 교체하지 않는다. 실제 파일별 목록은 구현 직전 rg로 재확인한다.

아래는 아직 실행하지 않은 인수 계획이다.

- endpoint별 독립 키·최초 노출·목록/로그 비노출, 다른 소유자 및 CSRF 거절, 생성 rollback.
- GCM 정상 복호화, ciphertext/tag/nonce/AAD 변조 및 행 바꿔치기 거절, nonce 중복 거절, 보호키 누락/불일치.
- 같은 DB/보호키의 두 앱 교차 송신, 해당 endpoint 키만 receiver에서 검증, 알 수 없는 ID의 legacy fallback 금지.
- 전환 전 PENDING/RETRY_WAIT/DEAD와 전환 후 새 작업 공존, 재시도/재처리의 고정 키 유지, 접수/전환 경쟁.
- A와 구버전 혼합 중 legacy 유지, 두 앱 A 이후 B 활성화, B→A rollback 후 신규·legacy 정상, A 이전 rollback 차단.
- 키 오류에서 외부 요청 없음·DEAD 사유·다른 endpoint 정상, 외부 HTTP 중 DB 트랜잭션 없음, lease 회귀.

## 이번 완료 범위와 다음 작은 작업

설계 초안 작성만 완료. 구현·테스트·Azure 점검·암호 성능 측정·이전 실행은 미실시. 다음은 초안을 사용자와 검토하고 A의 정확한 구현 범위를 정하는 일이다. 전체 키 관리·회전 UI를 한 번에 구현하지 않는다.

학습 과제: “DB만 유출”과 “앱 VM까지 유출”에서 공격자가 얻는 값을 각각 적고, nonce와 보호키를 같은 것으로 취급하면 왜 안 되는지 설명해 보기.

## 암호 근거

[NIST SP 800-38D](https://csrc.nist.gov/pubs/sp/800/38/d/final)의 §5.2.1.1, §8과 Appendix A를 확인했다. GCM은 AAD를 암호화하지 않고 인증하며, 같은 키에서 IV의 유일성이 중요하고 96비트 IV가 권장된다. 위 길이는 설계 설정값이지 실측값이 아니다. 삭제/백업 복원으로 UNIQUE 이력이 사라질 수 있으므로 nonce의 DB 제약만을 전체 수명 유일성의 증명으로 주장하지 않는다. 키 행은 보존하고, 과거 DB로 복원 후 신규 암호화는 새 protection key ID/키로 수행한다. 암호 호출 한도와 충돌 재시도 상한은 구현 계획에서 확정하고 무한 재시도하지 않는다.

## 초안 검토 보완

독립 설계 검토에서 아래 조건을 추가했다. 실제 실행 검증은 아니다.

- UNIQUE(endpoint_id, id)를 키 테이블에 두고 deliveries(endpoint_id, signing_key_id) 및 endpoints(id, current_signing_key_id)에 복합 FK를 걸어 타 endpoint 키 참조를 차단한다.
- worker claim 전에 DB의 사용 중 protection_key_id 전체가 로컬에 있는지, 두 앱이 동일 보호키 challenge를 검증하는지 확인한다. 누락된 노드는 readiness/claim을 차단한다. 운영 중 키 묶음 변경도 새 참조를 만들기 전에 두 앱에 먼저 공급한다. 행 하나의 GCM 인증 실패와 노드 설정 누락을 혼동해 정상 작업을 DEAD로 만들지 않는다. 파일 권한/읽기 실패 등 노드 오류도 claim 차단 사유다.
- B 활성화 전 구버전 앱 프로세스 및 실행 중 worker가 남지 않았음, 두 receiver의 신규 검증 지원, 두 앱의 보호키 교차 검증을 확인한다. DB 활성화 상태는 일반 제품/API 키로 수정할 수 없으며 배포 운영자만 변경한다.

## A2 구현 시 보호키 오배포 방어 보완 — 2026-12-05

파일 길이/권한만으로 올바른 보호키인지 판별할 수 없으므로 signing_protection_keys에 보호키 ID와 SHA-256 fingerprint를 등록한다. 이는 고엔트로피 무작위 보호키의 비밀이 아닌 검증값이며 암호화 키의 대체물이 아니다. 보호키는 임의 비밀번호를 늘린 값이 아니라 SecureRandom으로 생성한 32바이트여야 한다. 기존 키 참조가 있을 때 registry 누락/파일 값 불일치는 readiness/선점을 차단한다. 자동으로 현재 로컬 파일의 fingerprint를 DB에 덮어써 불일치를 숨기지 않는다. 신규 발급 B에서 운영자가 사전에 등록한 보호키 검증값을 사용하며, 파일과 registry를 함께 백업·관리해야 한다.

A2는 짧은 DB 조회 후 재검증한 보호키로 복호화하고 트랜잭션 밖에서 HTTP를 호출한다. 선점 후 파일/registry가 바뀌어도 legacy로 대체하거나 정상 작업을 DEAD로 만들지 않고 lease 복구 대상으로 남긴다. 실제 두 VM 준비 확인과 배포 마운트 변경은 A3 범위다.

보호키 ID는 불변 버전이다. 다른 키로 교체할 때 기존 ID의 fingerprint를 갱신하지 않고 새 ID/registry 행/파일을 추가한다. 기존 암호문이 참조하는 ID와 파일은 유지한다. A2는 registry 쓰기 API를 제공하지 않는다. DB 쓰기 권한을 탈취한 공격자나 운영자의 수동 데이터 변경까지 자동으로 복구하지 않는다.

## B1 발급과 전환 상태 — 2026-12-05

endpoint_signing_configuration의 singleton 행은 기본 disabled이며 활성 보호키 registry를 참조한다. 신규 생성은 프로젝트 잠금 후 configuration FOR SHARE를 읽고, enabled인 경우 inactive endpoint·암호문 키·현재 키 참조를 한 트랜잭션에 저장한다. 원문은 생성 전용 응답에만 있고 no-store로 응답한다. 전환 상태가 누락되면 생성/준비 상태를 fail-closed로 처리한다. 운영 전환을 실제로 여는 작업은 두 앱/수신기/하한 준비 확인 후 별도 범위다.

동일 보호키를 두 ID로 등록하면 UNIQUE(protection_key_id,nonce) 경계가 실제 AES 키 경계와 달라질 수 있으므로 registry fingerprint에도 UNIQUE를 둔다. 같은 보호키의 별칭 등록을 거절하고, 회전은 반드시 새 보호키 원문과 새 ID를 사용한다. 암호문 INSERT의 nonce 충돌은 ON CONFLICT DO NOTHING으로 처리해 transaction abort 없이 새 nonce로 최대3회 재암호화한다. 반복 실패 시 endpoint 생성 전체를 rollback한다.

최초 노출 응답이 늦게 도착해도 닫은 창·다른 프로젝트·로그아웃 이후 화면에는 표시하지 않는다. 생성은 완료될 수 있지만 원문 재조회는 제공하지 않고, 대상은 비활성으로 유지된다. 키 분실/준비키 재발급은 후속 기존 대상 전환 작업에서 처리한다.

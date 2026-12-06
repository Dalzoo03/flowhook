# B2 기존 endpoint 키 준비·명시 전환

> Execute inline with executing-plans and test-driven-development. Commit/push/deploy forbidden without user request.

**Goal:** 현재 전달을 유지하며 새 키를 최초 표시·사전 등록하고 명시 전환한다. 비활성 신규 대상의 키 분실도 같은 준비 경로로 복구한다. 키 교체 전용 UI는 원래 후속 범위라 추가하지 않고 소유자 API와 운영 절차를 제공한다.

**Choices:** 기존 프로젝트 advisory lock을 이벤트 접수/생성/일반 수정/준비/전환에 공통 적용한다. 같은 project 내 접수와 전환을 직렬화하므로 새 이벤트 SQL 잠금/새 버전 체계가 필요 없다. V12 pending key FK는 endpoint당 최신 준비키 하나만 가리킨다. 재준비 시 이전 후보는 활성화 불가이며 키 행은 삭제하지 않는다.

- [x] V12: cutover_enabled default false + requires enabled CHECK로 B1 발급과 B2 준비/전환 롤아웃을 분리한다. endpoints.prepared_signing_key_id nullable UUID와 endpoint 소속 복합 FK, current와 동일 값 금지. Endpoint/Entity에는 비밀이 아닌 준비 ID를 노출한다.
- [x] POST /api/projects/{project}/endpoints/{id}/signing-keys: owner/CSRF + 프로젝트 잠금 + enabled/cutover_enabled configuration. 새 키를 저장하고 pending만 변경한다. 반환 PreparedSigningKey(signingKeyId,expectedCurrentKeyId,expectedUrl,signingKey), 원문 최초1회/no-store/toString redaction. 현재 active/current/delivery는 유지.
- [x] POST .../{id}/signing-keys/activate: {signingKeyId,expectedCurrentKeyId(nullable legacy),expectedUrl,receiverReady:true}. URL·현재 키·최신 pending 일치 및 복호화 가능성 확인 후 current←pending,pending←NULL. 현재 활성 여부는 유지한다. 이미 current인 같은 키의 재요청은 확인만 반환하며 다른 pending을 지우지 않는다. 잘못된 입력400, 상태 충돌409, node 키 설정 불가503.
- [x] EndpointService.update도 프로젝트 잠금을 얻은 뒤 Entity를 읽는다. 잠금 없이 읽은 Entity가 전환된 current 키를 ORM UPDATE로 되돌리는 것을 방지한다. 접수/전달의 고정 참조는 변경하지 않는다.
- [x] DeliverySigningKeys의 공통 복호화 경로를 sign/validate에서 재사용한다. validate는 원문을 반환하지 않고 손상된 후보는409, 노드 설정은503으로 구분한다. 준비만 된 과거 보호키 파일을 readiness에 무조건 추가해 정상 legacy 작업을 중단시키지 않는다.
- [x] RED→GREEN: 준비 전/후 접수·전환 전/후 key ID 보존, active 유지, 첫 노출/no-store/GET 비노출, 키 분실 재준비·낡은 후보/기대 키/URL 충돌, 명시 수신기 확인, 반복 활성화, 보호키 실패/손상 후보 무변경, 소유권/CSRF/disabled, 실제 advisory 대기와 일반 수정 후 새 키 보존.
- [x] migration 기대값 갱신, 표적/전체 JUnit·receiver 검사·빌드 및 기존 UI 회귀를 실행·기록한다. 운영 API 절차·분실/유출 대응 한계·STATUS/progress 갱신. 실제 원격 키 공급/전환은 하지 않는다.

# 053 — B2 기존 대상의 키 준비·명시 전환

2026-12-05. 사용자 “계속해봐 왜 막힌거야” 요청을 반영해 [계획](../superpowers/plans/2026-12-05-endpoint-key-cutover.md)의 구현/검증을 진행했다. 시작 시 STATUS/052/관련 코드·명세를 읽었다. 당시 설계 준비 단계였고, 실제 테스트 착수에서는 Docker daemon이 내려가 있어 초기화가 실패했다. Docker.app을 시작해 복구했으며 이 두 실패는 기능 RED로 보지 않는다. 원본 red-api/red-update-lock은 [실험 폴더](../experiments/b2-cutover/)에 보존했다.

## 기준·원인·선택

기존 대상은 새 키 사전 준비·명시 전환 API가 없었다. 일반 설정 수정도 프로젝트 잠금 없이 Entity를 읽어, 새 키 전환과 경쟁하면 ORM UPDATE가 옛 키를 덮어쓸 수 있었다. [기능 RED](../experiments/b2-cutover/red-functional.txt)·[XML](../experiments/b2-cutover/red-xml/)에서 API404와 실제 advisory 대기 부재를 확인했다.

새 event SQL 잠금/버전 체계를 늘리는 대신 기존 프로젝트 advisory lock을 재사용했다. EventService.accept/create와 일반 update/준비/전환이 같은 순서로 잠근다. 원래 프로젝트 단위 직렬화에 설정 수정도 참여하므로 경합 비용은 있으나 성능을 측정하거나 개선률을 주장하지 않는다. 정상 이전과 유출 사고 시 폐기는 별개다.

## 구현

- V12 pending key UUID/endpoint 소속 복합 FK 및 current와 동일 후보 금지. 최신 후보 하나만 가리키고 이전 키 행은 삭제하지 않는다.
- owner/CSRF 준비 POST는 새 키를 한 번 표시(no-store/redacted DTO)하고 pending만 바꾼다. current/active/과거 delivery는 유지한다.
- 활성화 POST는 최신 후보·기대 current·URL·수신기 등록 확인값·실제 복호화를 검사한다. 상태 충돌409/노드 보호키503를 구분한다. 활성 상태는 유지한다. 이미 current인 같은 키 요청은 새 후보를 지우지 않고 확인만 반환한다.
- 공통 decrypt를 sign/validate에 재사용해 원문을 외부로 반환하지 않는다. HTTP는 기존 claim 커밋 후 트랜잭션 밖 경로 그대로다.
- 일반 update도 Entity를 읽기 전에 프로젝트 잠금을 얻는다. 실제 pg_locks 대기를 관측하고 전환 후 새 키가 일반 수정으로 되돌아가지 않는 회귀를 추가했다.

## 롤링 배포 보완

B1 발급 enabled가 이미 true일 수 있어 B2 새 노드 한 곳만 올라온 상태에서 전환이 열리면 구버전 일반 수정이 잠금을 무시할 수 있다. V12에 별도 cutover_enabled default false를 추가했다. [추가 RED](../experiments/b2-cutover/red-cutover-gate.txt)·[XML](../experiments/b2-cutover/red-cutover-gate.xml)로 기존 enabled만으로 준비가 허용되는 문제를 확인해 두 flag를 모두 검사하도록 했다. CHECK로 발급 닫힘/전환 열림 조합을 금지한다.

운영자는 두 앱 모두 B2인지, 구버전 요청/worker가 drain됐는지 확인한 뒤 전환을 연다. 이전 코드 rollback 전에는 두 flag를 닫고 설정 공유 잠금 중인 진행 작업 종료를 기다려야 한다. 전달 호환 라벨1만으로 B2 쓰기 경로 준비를 증명하지 않는다. 운영 값은 실제로 변경하지 않았다. 독립 리뷰에서 기본 닫힘/공유 잠금/제약 보완에 구체적 결함 없음 확인(리뷰어는 실행하지 않음).

## 실제 검증·한계

표적 실행의 한 실패는 테스트가 보호키 파일을 재생성하며600 권한을 복원하지 않아 기대409 대신503을 받은 경우다. [첫 표적 출력](../experiments/b2-cutover/green-targeted.txt)·[XML](../experiments/b2-cutover/first-targeted-xml/)을 보존하고 fixture만600으로 복원했다. 제품 권한 검사는 완화하지 않았다.

최종 `./scripts/backend.sh test receiverCheck assemble` exit0 / BUILD SUCCESSFUL. JUnit196개 새 실행(실패/오류/건너뜀0), receiverCheck 실제 loopback 및 assemble 성공. [최종 출력](../experiments/b2-cutover/final-suite.txt)·[최종 XML](../experiments/b2-cutover/final-xml/)·[조건·집계·이전 원본](../experiments/b2-cutover/summary.json). 앞선194개/별도1개 실행도 보존했으며 최종196개와 구분한다. 기존 Node UI 회귀10개도 성공했다.

실제 sender service→HTTP Receiver 통합에서 준비 전 전달, 전환 전 queued legacy 전달, 전환 후 개별 키 전달이 모두 성공하고 각각 수신 업무 반영을 남겼다. 준비/전환 시 과거 delivery 키를 변경하지 않았다. 서버 두 VM 실험이나 실제 receiver 키 공급은 아니다. receiverReady는 소유자 확인이며 실제 등록의 자동 증명이 아니다.

## 운영·학습·다음

[운영 절차](../ENDPOINT_KEY_MIGRATION.md)에 준비/등록/명시 전환/분실 재준비/낡은 응답/rollback 전제와 유출 사고 한계를 적었다. 교체 전용 UI·옛 작업 자동 취소·수신기 키 자동 폐기는 구현하지 않았다. 유출 사고는 endpoint 중지 후 옛 작업 처리 정책을 사용자와 결정해야 하며 정상 이전 성공을 비상 복구 완료로 주장하지 않는다.

학습: 두 단계 키 전환, 기대 상태 비교, 같은 key 요청의 멱등성, JPA stale field overwrite와 advisory lock, 롤링 버전 간 쓰기 계약 차이를 다뤘다. 작은 과제: EndpointService.update의 프로젝트 잠금을 제거하면 어떤 순서에서 새 key ID가 사라질 수 있는지 설명하기.

다음은 인수표의 여러 대상 중 일부 실패·중지/재개·정확한 재시도 등 부분 항목을 실제 근거로 보완한다. 커밋/푸시/배포·운영 계정/인증 설정·원격 상태는 변경하지 않았다.

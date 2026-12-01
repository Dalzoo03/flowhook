# 025 — 대상별 전달 검색 인덱스

2026-11-24. 로드맵의 조회 실행계획 학습을 작은 작업으로 진행한다.

## 재현과 변경

DeliveryQueries의 실제 목록 SELECT(프로젝트 소유 범위 JOIN과 최신 시도 LATERAL 포함)를 사용한다. 격리 PostgreSQL에 이벤트/전달10000건을 만들고 대상2의 작업은100건당1건으로 배치했다. 통계 갱신 뒤 대상2 최신21건 검색에서 기존 PK 역순 스캔은21건을 반환하면서1980건을 필터로 버렸다. V8 적용 후 대상 인덱스를 사용해야 한다는 테스트가 수정 전에 실패했다.

V8은 deliveries(endpoint_id,id DESC) 인덱스 하나만 추가한다. API·페이지 형식·사용자 데이터는 바꾸지 않는다. 이벤트ID 필터는 기존 events(project_id,event_id) 유일 인덱스가 있고, 모든 필터 조합에 인덱스를 추가하지 않는다. production SELECT를 같은 패키지의 실행계획 테스트에서 재사용한다.

## 검증 상태

`./scripts/backend.sh test receiverCheck assemble` 성공. JUnit165개, 실패·오류·스킵0, 수신기실제HTTP자체검사·빌드성공. 이전162개+024경계2개+이번실행계획1개다. V8에 맞춰 기존 마이그레이션 테스트의 적용개수·최신버전 기대값을 갱신했고 기존 이력 보존 검사는 유지했다.

최종 실제계획: 적용전 deliveries_pkey 스캔에서1980건필터제외/공유버퍼47hit, 적용후 idx_deliveries_endpoint_id에서21건직접조회/24hit+3read. 두 경우 결과는같은최신21건이며전체10000건보존. 전체쿼리실행0.167ms→0.083ms는한번관측한값으로성능비율을보장하지않는다. [실행계획 원문](../experiments/delivery-search-plan.txt)을저장했다. git diff --check 성공.

## 학습·제한·다음

작은 과제: 인덱스 첫 열이 endpoint_id이고 둘째가id인 이유를 WHERE/ORDER BY와 연결해 설명해본다. 희소한 대상에서 PK 역순 조회가 버리는 행을 EXPLAIN의 Rows Removed by Filter로 확인한다.

단일 로컬 표본의 실행시간을 운영속도 향상률로 환산하지 않는다. 작은 테이블이나 분포가 다른 환경에서는 PostgreSQL이 다른 계획을 선택할 수 있다. 인덱스는 저장공간과 쓰기 비용을 추가한다. 이 migration은 일반CREATE INDEX라 쓰기 잠금이 발생할 수 있으며, 운영대용량 적용 전 동시생성/정비창을 별도로 검토한다. 기존 Flyway 파일은 수정하지 않는다. 이번 작업은 사용자 DB에 migration을 직접 적용하지 않는다. 커밋·푸시·배포하지 않는다.

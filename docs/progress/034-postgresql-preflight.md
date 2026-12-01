# 034 — 관리형 PostgreSQL 생성 전 확인

2026-11-29. CLI 로그인 후 Azure for Students Enabled와 기존 rg-flowhook-dev 리소스 조회 확인. Korea Central 기능 응답에서 Standard_B1ms 확인. 이는 실제 생성 성공/무료 혜택 자격 보장이 아니다. 기존 VNet 172.16.0.0/16, 앱 subnet 172.16.0.0/24. 관리형 PostgreSQL 기존 서버는 없음.

## 선택·트레이드오프

후보는 PostgreSQL17/Burstable B1ms/32GB/HA끔. 기존 앱 subnet을 변경하지 않고 별도 delegated subnet 및 private DNS로 앱 VM과 연결하는 방향이다. Public DB 개방 대신 DNS 비용과 네트워크 구성이 추가된다. 아직 네트워크/DB 리소스를 생성하지 않았다.

## 검증·비용 제한

Azure 공식 Retail Prices API(serviceName Azure Database for PostgreSQL, armRegionName koreacentral, Consumption)에서 B1MS 0.026USD/hour 확인. 730시간 약18.98USD는 컴퓨팅만의 공개 정상가 계산이며 저장소/백업/DNS 및 구독별 할인·무료 제공량을 포함하지 않는다. 학생 공식 페이지에 PostgreSQL 무료 제공량은 안내되지만 사용자 구독 적용 여부는 CLI로 확정하지 못했다. 무료 전제의 요청이므로 생성 전에 포털 무료 서비스 항목 확인이 필요하다. 제품 코드 변경/테스트/성능 측정은 해당 없음. 계정 설정 변경/배포/커밋·푸시 없음.

다음: 사용자 구독 무료 서비스의 PostgreSQL 혜택 확인 후 DB 생성. 이번은 사전 확인 완료, 생성 미완료다.

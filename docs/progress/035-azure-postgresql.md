# 035 — Azure 관리형 PostgreSQL 구축

2026-11-29. 사용자 화면으로 무료 PostgreSQL 컴퓨팅750시간/저장소32GB/백업32GB 및 2027-11-05 만료 확인. 사용자가 서버 구축을 요청했다.

## 선택·책임·트레이드오프

PostgreSQL17/Burstable B1ms/32GB/HA끔/7일백업/자동저장소확장끔을 요청한다. 기존 앱 VM과 DB를 분리하고 전용 delegated subnet 172.16.1.0/24 및 Private DNS를 사용한다. DB 공용 개방 대신 DNS 비용과 네트워크 운영이 추가된다. 무료량 밖의 사용이나 부가 서비스 비용은 별도다. HA끔은 비용을 줄이지만 자동 대기 서버 장애 전환이 없다.

## 진행 중 검증

- 기존 서버 없음과 앱 subnet 172.16.0.0/24 확인.
- snet-postgres 생성 및 Microsoft.DBforPostgreSQL/flexibleServers delegation 확인.
- 첫 생성 MissingSubscriptionRegistration. 서비스 provider 등록 후 Registered 확인하고 재요청.
- 다음 생성 PrivateDnsZoneNameNotValid. private.postgres.database.azure.com 영역을 명시 생성하고 DNS/subnet 리소스 ID로 재요청.
- 앱 VM은 할당취소 상태에서 연결 검증을 위해 시작해 running 확인.
- 관리자 비밀번호는 로컬 프로젝트 밖 ~/.flowhook-infra/postgres-admin-password 권한600으로 생성, 채팅/프로젝트에 원문 출력·복사하지 않음.

최종 생성·연결 결과는 아래 후속 기록으로 구분한다. 커밋·푸시 없음.

## 추가 확인

- Azure VM에서 Run Command로 Docker29.1.3/Compose2.40.3 실행 확인. SSH키 내용은 읽지 않음.
- Microsoft.DBforPostgreSQL provider Registered. DNS 영역 private.postgres.database.azure.com 및 link-flowhook-vnet Completed 확인.
- 서버 리소스가 Provisioning 상태로 조회됨. version17/Standard_B1ms/32GB/HA Disabled/PublicNetworkAccess Disabled 확인. 아직 Ready 확인 전이므로 구축 완료라고 보고하지 않음.

## 첫 생성의 최종 결과와 재시도

- 첫 장시간 생성은 OperationTimedOut으로 Azure 자동 rollback. 후속 show ResourceNotFound로 서버 없음 확인. 구축 완료가 아님.
- 첫 VM TLS 검사는 서버 초기화 중 DNS 미생성으로 실패. 성공으로 해석하지 않음.
- subnet delegation 정상, NSG/routeTable 없음, DNS VNet link Completed 확인. 일시적 Azure 지연/네트워크 의존성/배치 용량을 가설로 구분했으나 원인은 확정 못함.
- 사용자 재시작 요청 후 기존 subnet/DNS를 재사용해 동일 B1ms/32GB 사양으로 1회 재시도. 비싼 SKU/공용접근/다른 지역으로 임의 전환하지 않음.

## 재시도 최종 결과 — 미완료

동일 B1ms 재시도에서 SkuNotAvailable(Specified SKU is not supported in this region) 반환. 사전 SKU 목록의 노출은 실제 배치 가용성 보장이 아니었다. 최초 timeout의 내부 원인까지 확정하지는 못한다. 후속 DB list에서 Dropping 확인. 무료 대상 밖 SKU로 확대하거나 지역을 임의 변경하지 않았다. 원래 할당취소였던 앱 VM은 비용 방지를 위해 deallocate 재요청했다. 서브넷/DNS 영역/link는 유지되므로 DNS 부가 비용 가능. 다음은 Korea Central 재시도 시점 또는 Japan East 등에서 앱/DB를 같은 지역에 배치하는 선택 필요. 실제 구축 완료/SQL 연결 성공 아님. 사용자 학습 과제: SKU 목록 조회와 실제 생성 가용성의 차이를 설명해보기.

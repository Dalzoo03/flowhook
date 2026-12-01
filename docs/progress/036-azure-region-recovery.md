# 036 — B1ms 배치 실패 후 Japan East 대안

2026-11-29. Korea Central SkuNotAvailable 이후 사용자가 자율 해결을 요청했다. 무료 B1ms/32GB/HA끔을 유지하며 허용된 가까운 지역 Japan East를 선택했다. 앱과 DB의 지역 간 지연·전송비를 피하기 위해 DB 성공 후에만 같은 지역 앱 VM을 준비한다. 기존 한국 VM은 할당취소 상태로 유지하며 삭제하지 않는다.

## 실제 진행

- 기존 DB Dropping 확인. Japan East capability에도 B1ms가 보이지만 실제 생성 성공과 구분한다.
- vnet-flowhook-jpe 10.30.0.0/16, snet-app 10.30.0.0/24, DB delegated snet-postgres 10.30.1.0/24 생성.
- 기존 private.postgres.database.azure.com에 link-flowhook-jpe Completed 확인.
- Azure 공식 REST API 2024-08-01로 network subnet/DNS ID를 명시해 pg-flowhook-jpe 생성 요청 접수. 비밀번호는 프로젝트 외부 기존 파일에서 전달하고 임시 요청파일 권한600을 사용 후 삭제, 원문 출력 없음.
- 리소스 조회: Japan East/Standard_B1ms/PublicNetworkAccess Disabled, 현재 Provisioning. Ready/접속 성공은 아직 아님.

제품 코드·테스트는 변경하지 않음. 최종 결과는 후속 기록으로 구분한다. 커밋·푸시 없음.

## 최종 결과 — DB 및 앱 호스트 구축·연결 검증 완료

- pg-flowhook-jpe: Ready, PostgreSQL17/Standard_B1ms/32GB/HA Disabled/자동확장 Disabled/7일백업. PublicNetworkAccess Disabled, Japan East 전용 subnet/DNS ID 확인.
- flowhook DB UTF8 생성·조회 성공.
- vm-flowhook-jpe: Ubuntu24.04 x64, Standard_B2als_v2(기존 앱과 동일2vCPU/4GB), StandardSSD30GB, 기존 SSH 공개키 재사용. 개인키 내용을 읽지 않음.
- nsg-flowhook-jpe는 현재 사용자 egress IPv4 /32의 SSH22 규칙 하나만 추가. 앱8080/DB5432/수신기9090을 인터넷에 개방하지 않음. 공용 IP는 외부 이미지 pull 및 제한 SSH용이며 별도 비용 가능.
- Docker29.1.3/Compose2.40.3/psql16.15 설치 확인.
- SSH 접속 시 기존 프로젝트 개인키 권한0644로 거절됨. 내용 변경 없이600으로 제한한 뒤 접속 성공.
- VM에서 DB FQDN이10.30.1.4로 해석됨. sslmode=verify-full 및 시스템 CA로 psql 인증 성공. pg_stat_ssl TLSv1.3/ssl=true 확인. BEGIN/임시테이블/INSERT/COUNT=1/ROLLBACK 성공. 영구 테스트 테이블/행을 남기지 않음.
- VM03:00 KST(18:00UTC) 자동종료 Enabled. 첫 auto-shutdown 지역 오류는 --location japaneast로 수정. 이번 검증 완료 후 비용 절약을 위해 VM 할당취소 요청.
- firewall-rule list는 private 서버에서 지원되지 않는다는 오류를 반환했으므로 방화벽 목록 성공으로 보고하지 않음. 공용 차단은 network.publicNetworkAccess와 private IP/TLS 연결로 확인.

## 판단·제한·다음

한국 리전의 최초 timeout 원인은 미확정. 후속 Korea Central 실제 요청의 SkuNotAvailable과 Japan East 실제 Ready를 근거로 가까운 허용 지역으로 옮긴 것이 효과가 있었다. 서비스 기능 목록만 보고 생성 가용성을 단정하지 않는다. 새 앱과 DB를 같은 VNet/지역으로 배치해 지역 간 DB 트래픽·피어링을 피했다.

사용자 화면의 무료량 범위에 맞춘 설정이며 최종 청구서0원까지 검증한 것은 아니다. Private DNS/VM디스크/공용IP 비용은 별도다. 기존 한국 VM/디스크/IP는 임의 삭제하지 않았으므로 잔여 비용 가능. 기존 한국 실패 DB의 정리 여부는 후속 resource list 결과로 구분한다.

FlowHook 앱/수신기 컨테이너 배포·Flyway 적용·실제 이벤트 전송은 아직 하지 않았다. 제품 코드 변경이 없어165개 제품 테스트 재실행은 해당 없음. 이번 검증은 실제 원격 DB TLS·SQL 기능 검사다. 다음은 ECR pull 인증과 앱/수신기의 관리형 DB 연결·배포를 작은 작업으로 진행한다. 학습 과제: DB Ready와 앱에서 SQL 연결 성공이 다른 검증인 이유, verify-full이 확인하는 내용을 설명해보기.

## 최종 정리 확인

Azure DB list에 Japan East pg-flowhook-jpe Ready 한 개만 확인되어 기존 한국 실패 DB는 정리 완료. Japan East VM deallocated 확인. .gitignore에 *.pem/*.key를 추가해 프로젝트에 놓인 개인키의 실수 커밋을 방지했고 git check-ignore로 해당 키가 제외됨을 확인. 키 내용은 읽지 않았다. git diff --check 성공.

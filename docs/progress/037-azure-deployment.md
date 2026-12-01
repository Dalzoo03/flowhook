# 037 — ECR 이미지로 Azure 실제 배포

2026-11-29. 사용자가 구축한 Japan East 환경에 앱/수신기 배포를 요청했다.

## 기준·선택·책임

변경 전: 관리형 PostgreSQL과 Docker VM만 존재하고 앱 컨테이너는 없었다. 기존 compose.yaml은 로컬 PostgreSQL 컨테이너에 의존하므로 관리형 DB용 infra/compose.azure.yaml을 별도로 추가했다. 기존 로컬 실습을 바꾸지 않고 DB 주소/TLS/계정과 원격 실행만 분리한다. ECR 기존 immutable digest 두 개를 사용하고 새 앱 소스 빌드/이미지 교체는 하지 않았다.

앱 flowhook_app과 수신기 flowhook_receiver에 DB 로그인·자기 스키마 권한만 부여했다. 앱 계정은 Flyway 실행을 위해 public 스키마 DDL이 가능하므로 운영에서 migration/runtime 역할을 완전히 분리한 것은 아니다. 둘 다 superuser/DB생성/역할생성 권한 없음. 상호 스키마 USAGE 불가를 실제 확인했다. 관리자 접속은 최초 역할 구성에만 사용하고 컨테이너에는 넣지 않았다.

앱은 loopback8080, 수신기는 컨테이너 내부망에만 바인딩한다. 도메인/HTTPS/로드밸런서 구성 전에는 SSH 터널로만 접속한다. SSH22는 사용자IP/32만 허용. 임시 ECR 인증으로 이미지를 받고 인증 디렉터리를 삭제했으며 장기 AWS 키를 VM에 복사하지 않았다.

## 실제 원격 검증

- VM /opt/flowhook의 compose.yaml/app.env/receiver.env/.env는 권한600, 상위 디렉터리700. 비밀번호는 프로젝트 밖 로컬과 VM 파일에만 보관, 원문 출력 없음.
- docker compose config --quiet, ECR pull, up 성공. 앱/수신기 digest는031/032와 같음.
- 앱/수신기 모두 UID10001, 공유 서명키 파일600:10001.
- JDBC sslmode=verify-full 및 시스템 CA로 관리형 DB 연결. 앱 Flyway 성공 이력8개, 수신기 독립 스키마 초기화. readiness UP.
- 기존 scripts/load-check.py를 원격 loopback에서 합성5건으로 실행: 세션·CSRF 로그인 → 별도 테스트 프로젝트 → 대상/키 발급 →202 접수5건 →SUCCEEDED5건 →성공counter+5. 키는 폐기하고 대상은 비활성화.
- 수신기 business_effects5개, 앱/수신기 각각 상대 스키마 USAGE=false, rolsuper=false 확인.
- 앱/수신기 컨테이너 restart 후 readiness UP 및 business_effects5개 보존.
- 로컬127.0.0.1:18080에서 SSH 터널로 원격 readiness UP 확인.
- [실측 보고서](../experiments/azure-deployment-smoke.json): 순차5건 접수 p50 37.969ms/p95 178.610ms, 완료 관측 p50 1166.367ms/p95 1242.906ms. 표본5개의 p95는 사실상 최대값이며 0.5초polling/초기 warmup을 포함한다. 성능 개선이나 운영 p95로 해석하지 않는다. 로컬25건 실험과 조건이 달라 직접 개선율 비교하지 않는다.

## 접근·비밀·운영 상태

http://localhost:18080/ 는 이 Mac의 SSH 터널을 통해 실제 Azure 앱에 접속한다. 사용자명 admin. 관리자 비밀번호는 프로젝트 밖 ~/.flowhook-infra/azure-admin-password(600)에 보관했다. 해당 내용은 기록/채팅에 출력하지 않았다. 앱/수신기 DB 비밀번호는 별도 deployment-secrets.json(600). VM의 environment 파일은 관리자/호스트 접근자가 읽을 수 있어 완성된 비밀 관리 서비스가 아니다.

VM은 이번 배포 후 실행 상태로 유지하고03:00KST 자동종료 설정을 유지한다. DB는 Ready 유지. 기존 한국 VM은 할당취소 상태다. 앱 VM/디스크/IP/DNS/ECR 및 무료량 초과는 비용 가능. 임의 커밋·Git푸시·LB/Kubernetes/Redis/Kafka/Grafana 설치 없음.

## 제한·학습·다음

외부 공개 도메인/HTTPS/CD/원격 rollback·서버 전체 재부팅은 아직 검증하지 않았다. 이번 restart 검증은 컨테이너 재시작이며 VM 장애 복구 증명이 아니다. 앱코드 변경이 없어165개JUnit을 이번에 재실행하지 않았으며 원격 통합 검증과 구분한다. 아직 demo allowlist 수신기만 지원한다. 학습: registry와 실행환경, 관리형 DB/스키마 권한 분리, private JDBC/TLS, SSH 포워딩, readiness와 업무 결과 차이.

작은 과제:localhost18080이 Mac의 Spring이 아니라 Azure 앱인 이유를 설명하고, 테스트 프로젝트의 전달5건을 화면에서 확인하기. 다음 작은 작업은 공개 데모용 HTTPS 진입점/도메인과 비용 결정 또는 실제 배포 CI/CD 구성 중 하나를 선택한다.

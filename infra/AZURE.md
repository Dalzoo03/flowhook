# Azure 실습 환경

2026-11-29 실제 구축 및 앱/수신기 배포 검증 완료.

| 항목 | 값 |
|---|---|
| 리소스 그룹 | rg-flowhook-dev |
| 지역 | Japan East |
| 앱 VM | vm-flowhook-jpe, Ubuntu24.04, B2als_v2 |
| VNet / 앱 subnet | vnet-flowhook-jpe / snet-app (10.30.0.0/24) |
| DB subnet | snet-postgres (10.30.1.0/24), PostgreSQL 위임 |
| DB | pg-flowhook-jpe, PostgreSQL17/B1ms/32GB |
| DB FQDN | pg-flowhook-jpe.postgres.database.azure.com |
| DB명 | flowhook |
| DB 공용 접근 / HA | Disabled / Disabled |
| TLS | VM에서 verify-full/TLS1.3 실제 확인 |

관리자 비밀번호는 프로젝트 밖 로컬 `~/.flowhook-infra/postgres-admin-password`에 권한600으로 보관한다. 파일을 Git에 넣거나 채팅·로그에 출력하지 않는다. 앱 배포 전에 앱용 최소 권한 계정과 비밀 전달 방식을 구성한다. SSH 개인키 역시 프로젝트에 커밋하지 않는다.

현재 앱 배포 후 VM은 실행 상태이며03:00KST 자동종료된다. 중지된 경우 아래 명령으로 시작한다.

```bash
az vm start -g rg-flowhook-dev -n vm-flowhook-jpe
az vm show -d -g rg-flowhook-dev -n vm-flowhook-jpe --query publicIps -o tsv
```

NSG는 설정 당시 사용자 IP의 SSH22만 허용한다. IP가 바뀌면 해당 /32 규칙을 갱신해야 한다. 8080/5432/9090 공용 개방은 하지 않았다. 자동 종료는03:00KST(18:00UTC).

학생 무료량은 DB B1ms750시간/저장소32GB/백업32GB, 사용자 화면 만료2027-11-05. 초과 사용과 DNS·VM디스크·공용IP는 별도 비용 가능. 기존 한국 VM은 중지 상태로 보존되어 디스크/IP 비용이 남을 수 있다. 이 문서는 청구0원 보장이 아니다.

036 당시에는 DB 연결/임시 SQL rollback까지만 검증했다. 이후 앱 배포 결과는 아래037을 따른다. [상세 기록](../docs/progress/036-azure-region-recovery.md).

## 실제 앱 배포 — 037

VM /opt/flowhook에서 compose.azure.yaml 사본과 private env 파일로 flowhook-azure 프로젝트를 실행한다. 로컬 PostgreSQL 컨테이너 없이 관리형 DB를 사용한다. 앱/수신기 DB 계정은 별도이며 public/demo_receiver 스키마로 분리한다. 앱은127.0.0.1:8080, 수신기는Docker 내부 전용이다.

이 Mac에서 http://localhost:18080/ SSH 터널 접속을 확인했다. 터널을 다시 열 때:

```bash
ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:18080:127.0.0.1:8080 -i /Users/dalzoo/Desktop/flowhook/flowhook-dev-key.pem flowhookadmin@20.48.36.202
```

VM 공용IP가 달라졌으면 위 Azure 조회 명령으로 갱신한다. 사용자명 admin, 비밀번호는 로컬 ~/.flowhook-infra/azure-admin-password(600)에 보관. 원문을 공유하거나 Git에 넣지 않는다.

VM 운영 명령:

```bash
cd /opt/flowhook
sudo docker compose -p flowhook-azure ps
sudo docker compose -p flowhook-azure restart
curl --fail http://127.0.0.1:8080/actuator/health/readiness
```

ECR 토큰은 다운로드 후 삭제했다. 이미지가 로컬에 남아 있으면 재시작에 재인증이 필요하지 않지만 새 pull에는 일회용 인증이 필요하다. 관리자 비밀번호를 바꿀 때 env 수정만으로 기존 DB 계정이 변경되는 것은 아니다.

실제 검증: 접수202 5건/전송SUCCEEDED5건/수신업무5건, 재시작 후readiness 및업무보존. 공개 HTTPS/도메인·LB·CI/CD는 다음 단계다. [037 기록](../docs/progress/037-azure-deployment.md).

## 2026-12-01 앱2대·관측·LB

최신 구성은 vm-flowhook-jpe(10.30.0.4)와 vm-flowhook-jpe-2(10.30.0.5), 동일 관리형DB/서명키/JDBC세션이다. 앱8080은private분산용으로바인딩하지만공용NSG차단은유지한다. 위037의loopback단일앱설명은당시상태다. 이미지 기준은 docs/experiments/azure-current-images.json. Git미커밋작업트리에서빌드한실습이미지다.

두VM을각각시작한뒤VM1로터널을연다(공용IP변경시조회해서갱신):

```bash
az vm start -g rg-flowhook-dev -n vm-flowhook-jpe-2
ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:18082:127.0.0.1:8082 -L 127.0.0.1:13000:127.0.0.1:3000 -i /Users/dalzoo/Desktop/flowhook/flowhook-dev-key.pem flowhookadmin@20.48.36.202
```

앱 http://127.0.0.1:18082/ , Grafana http://127.0.0.1:13000/ (admin, 비밀번호는프로젝트밖 azure-grafana-admin-password 파일). 이미포트가열려있으면중복터널을만들지않는다. VM1의별도Compose프로젝트 flowhook-lb와flowhook-monitoring은/opt/flowhook/load-balancer 및observability에있다. VM2에는node-exporter도실행한다. Docker의restart정책으로호스트재시작후복구한다.

Nginx ingress가VM1에있으므로VM1전체장애에는접속불가하다. 관리형Azure LB/공개TLS는미구현. GitHub자동배포는설정파일과OIDC가준비되었지만원격workflow실행은아직미검증. 두VM추가비용과중지후디스크/IP잔여비용을확인한다.

Grafana는최종점검중384MiB제한에서응답지연/메모리압박을관측하여768MiB로조정했다. health/대시보드와4개scrape대상복구확인. 장기안정성은추가관측한다.

## GitHub CI/CD 실제 실행 확인

2026-12-01 main5507f3c의[Actions attempt2](https://github.com/Dalzoo03/flowhook/actions/runs/46572124989/attempts/2)에서OIDC→ECR commit SHA게시→두VM순차digest배포/readiness성공. 위의미실행설명은당시상태다. GitHub는이저장소에immutable subject를사용하므로trust는실제OIDC메타데이터의저장소고유ID/environment:demo와일치해야한다. 긴수명키는업로드하지않았다. 새main의관련앱/배포파일변경은자동배포되고PR은verify만실행된다. 상세결과는docs/progress/042-github-cd-execution.md와원본JSON에보존한다.

## 배포 브랜치 변경 — 2026-12-01

현재Azure환경은dev에서배포한다. main의관련파일push로배포하지않는다. demo환경허용branch도dev하나. 기존042의main설명은당시실행기록이다. [브랜치운영](../docs/BRANCH_WORKFLOW.md).

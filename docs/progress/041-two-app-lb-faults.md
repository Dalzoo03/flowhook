# 041 — 앱 2대·분산·강제 종료 실험

2026-12-01. 사용자 승인 범위인 Azure 배포·Grafana·앱2대/LB/장애 실습을 실행했다. Git 커밋·푸시는 하지 않았다.

## 구성과 선택

Japan East B2als_v2 앱 VM2대가 같은 관리형 PostgreSQL17/B1ms와 JDBC 세션을 사용한다. 서명키도 동일하게 전달했다(원문 미출력). VM1의 Nginx가 private IP로 round-robin하며 SSH 터널로만 접근한다. 별도 관리형 LB 비용을 추가하지 않고 분산 동작부터 배우는 선택이다. VM1/LB와 DB는 단일 장애점이며 운영 HA가 아니다. 두 번째 VM·디스크·공용IP 비용은 발생할 수 있다. 두 VM 모두03:00KST 자동종료.

앱은 private 경유용0.0.0.0:8080, NSG는 공용8080을 차단한다. Nginx는127.0.0.1:8082. 일반 POST 재전송을 켜지 않고 eventId 중복 방지가 있는 /v1/events만 실패 시 재전송한다. Prometheus는 앱2개/호스트2개를 수집한다. 공유DB 상태 gauge는 max, 프로세스별 counter는 sum으로 집계한다.

## 동일 조건 비교

두 실험 모두 세션 수정 이미지5fcbfbde…/200ms지연 수신기/새 프로젝트/100건 순차접수/접수와 동시0.5초 완료polling. 1대 조건에서는 app2와 Nginx peer2를 중지한 뒤 복구했다.

| 실측 | 1대 | 2대 |
|---|---:|---:|
| 접수202/완료SUCCEEDED |100/100|100/100|
| 접수p95(ms) |370.212|365.926|
| 완료 관측p95(ms) |22630.069|6441.352|
| SUCCESS counter 증가 |100|100|

완료 시간에는 대기열·polling·네트워크가 포함된다. 이 표본에서는 완료p95 약71.5% 감소했으나 일반 처리용량/SLA/병목 확정 근거가 아니다. B시리즈 CPU credit, 워밍업, 네트워크는 통제하지 않았다. 반복 대규모 부하 미실행. 이전 잘못된 관측 방식 및401실패 보고서는 보존했다(040).

같은 시간대 Azure Monitor 1분5표본: DB CPU maximum18.950%, 메모리56.323%, 연결18. 짧은 순간 병목 부재를 입증하지 않으며 Grafana DB 패널을 구현한 것은 아니다.

## 강제 앱 종료 실제 검증

수신기 지연을 일시3초로 설정하고20건을 접수, PROCESSING2건을 확인한 뒤 app1을 SIGKILL했다. Nginx readiness20회 모두200, app2로 우회. 살아 있는 worker가 만료 lease1건을 UNKNOWN/LEASE_EXPIRED로 회수하여20건 모두SUCCEEDED(강제 종료부터56.604초). DB 수신장부는20전달/21수신/업무20건으로 중복업무 방지 확인. 외부 HTTP exactly-once 보장이 아니다.

app1 재시작 정책·실행 복구, 두 수신기의200ms 설정 복원, 실험 대상 비활성화와 키 폐기 성공. Prometheus 관측19표본에서 정상 앱 수2→1 변화 확인.

## 근거와 남은 한계

- ../experiments/azure-one-app-load.json, azure-two-app-load.json
- ../experiments/azure-app-failover.json, azure-failover-timeseries.json
- ../experiments/azure-db-metrics.json
- 호스트 자체 중단·복구는 별도 azure-vm-failover.json 결과를 따른다.
- GitHub workflow 파일/OIDC/두VM 순차배포 설정은 준비했지만 Git 커밋·푸시 승인 대기이므로 실제 GitHub Actions 실행 성공은 아직 주장하지 않는다.
- DB migration 이후 이전 앱으로 rollback 호환성, ingress/DB 장애 HA, 공개HTTPS, 운영백업복원은 미검증.

학습: HTTP 성공과 전달 완료 p95의 차이, worker 병렬화·lease 회수, 수신자 멱등 장부, 프로세스별 지표와 공유DB gauge의 집계 차이. 작은 과제: app1이 아닌 VM1 전체가 꺼지면 현재 구조가 버티지 못하는 이유와 관리형 LB로 바꿀 경계를 설명하기. 다음은 Git 승인 후 실제 Actions 실행과 결과 확인이다.

## VM 자체 중단·복구

vm-flowhook-jpe-2를실제deallocate(명령31.56초)한상태에서LB20요청모두200/app1응답확인. start명령43.94초후private readiness를기다려두backend분산20요청복구확인. 제어평면명령시간이며서비스복구SLA아님. VM1전체장애는실험하지않았다. 원본 azure-vm-failover.json에요청별시간/응답기록.

## 최종 관측 점검 중 발견한 Grafana 자원 제한

384MiB제한에서직접/api/health5초와대시보드API10초timeout. 컨테이너restart0/OOMfalse지만cgroup memory.events max953473회, memory.pressure full avg10 13.65%근방으로관측. 호스트가용메모리는약2.5GiB였다. 지표수집/앱은유지한채Grafana만768MiB로늘려같은health/dashboard요청을재검증한다. VM증설대신기존호스트의컨테이너한도를조정해추가VM요금을피하지만호스트공유자원경합가능성은남는다. 완전한원인확정이나장기안정성검증으로확대해석하지않는다.

배포/부하도구Python제어검사22개실제실행성공(17.687초), actionlint/shellcheck/git diff --check성공. 하네스PASS나개발자리뷰대체아님.

Grafana조정후동일요청실측:health137.91ms/databaseok, dashboard186.35ms/12패널. Prometheus4대상모두up, LB readinessUP확인. 재생성후짧은검증이며장기메모리안정성은추가관측필요. azure-final-health.json에기록. 이전Grafana비밀번호/세션/토큰은보고서에포함하지않았다.

## 수치 기록 상시 규칙 — 사용자 요청

2026-12-01 사용자 요청으로 AGENTS.md와측정절차에모든보고수치의원본/조건/단위/시각/실패결과보존규칙을추가했다. 이번작업의부하·장애·DB·최종health수치는위JSON과본문에보존되어있다. 문서변경만수행하여앱테스트/성능재측정은해당없음. 규칙문구와원본파일존재·JSON파싱·diff공백검사를확인했다. 다음작업에서도동일하게적용한다.

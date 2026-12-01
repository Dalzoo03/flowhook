# 039 — Prometheus/Grafana 실제 관측 환경

2026-11-29. CI/CD 준비·원격 배포/롤백 검증 뒤 Grafana 관측을 구성했다. 원격 GitHub 실행은 Git 승인 대기이므로 완료로 묶지 않는다.

## 기준·선택·트레이드오프

기존에는 Actuator 지표만 있었고 시계열 수집·그래프는 없었다. 기존 앱 VM에 독립 flowhook-monitoring Compose 프로젝트를 추가했다. Prometheus/Grafana/node-exporter는 공식 이미지를 pull 후 digest로 고정했다. 추가 모니터링 VM 요금 대신 앱과 CPU/메모리를 공유한다. Prometheus384MiB/Grafana384MiB/node64MiB 제한과2일/1GB 보존으로 학습 규모를 제한한다. 완성된 HA 관측 환경은 아니다.

앱 HTTP·송신 Timer histogram을 Spring JSON 설정으로 활성화했다. p95 API 응답과 송신HTTP p95를 구분하고 큐 포함 완료 시간은 별도 부하 보고서로 측정한다. 두 앱이 공유 DB의 상태 gauge를 내보내므로 max by(status)를 쓰며 sum으로 이중 집계하지 않는다. DB 대기는 Hikari pending이며 SQL별 실행 시간/CPU credit 분석까지 한 것은 아니다.

관리 포트는 host loopback9091/3000, node9100은 VM NSG의 인터넷 차단 상태에서VNet수집용이다. Prometheus는 현재 기존 앱 admin 인증을 private password_file로 사용한다. 이를 별도 최소권한 모니터링 주체로 분리하지 않은 제한이 있다. Grafana는 별도 비밀번호/익명접속·가입꺼짐, secret파일은해당UID400으로 마운트했다. 비밀번호 원문은 repo/로그에 없다.

## 실제 디버깅과 검증

- promtool check config 및 Compose config --quiet 성공.
- Grafana가9회 재시작하고 연결 reset. 로그에서 ._flowhook.yaml의 YAML control character 오류 재현. Mac tar의 AppleDouble 메타파일이 원인.
- 전송시 COPYFILE_DISABLE=1을 적용한 archive에 ._*가 없음을 assert하고, 기존 원격 메타파일만 삭제한 뒤 재시작. 대시보드 API200/12패널 확인. 일반 provisioning검사를 완화하지 않았다.
- Prometheus app/node scrape둘다up, error빈문자열.
- 실제 시계열 개수 HTTP histogram138, 송신histogram414, node CPU16, DBpending0 확인. [원본 결과](../experiments/azure-monitoring-observed.json).
- 앱 설정변경은 기존 digest를 Azure 보호명령으로 재배포해 readiness확인. Java코드변경없음.

## 접근·제한·학습·다음

이 Mac http://localhost:13000/ (SSH터널), admin. 비밀번호는 ~/.flowhook-infra/azure-grafana-admin-password(600)에만 보관. Prometheus는 localhost:19091. 포트의 공용 개방 없음.

현재 패널·수집·histogram 존재를 검증했으며 p95 성능 개선을 주장하지 않는다. 순차5건 smoke p95는운영지표가아니다. 다음은 같은 조건의1앱/2앱 부하와 중단 실험을 하며 Grafana시계열/별도완료시간을 함께 관찰한다. 작은 과제: APIp95가낮아도전달완료가느릴수있는이유와공유DBgauge의sum이틀린이유를설명해보기.

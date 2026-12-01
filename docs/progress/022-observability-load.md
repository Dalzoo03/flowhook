# 022 — 전달 지표와 작은 합성 부하 검증

기록일: 2026-11-18. 사용자 승인 범위의 최소 관측/합성 부하 작업이다.

## 이유와 구현

성공·실패와 남은 전달 수를 같은 방식으로 확인하기 위해 Actuator/Micrometer에 최소 지표를 추가했다. 전달 서비스가 HTTP 결과를 받은 직후, DB 결과 저장 전에 `DeliveryMetrics.record`를 호출한다.

- `flowhook.delivery.attempts`: 관측한 송신 결과 counter. outcome은 SUCCESS/HTTP_ERROR/TIMEOUT/NETWORK_ERROR/URL_BLOCKED/UNKNOWN의6개만 허용한다. 알 수 없는 값은 UNKNOWN으로 모은다.
- `flowhook.delivery.duration`: 같은 outcome별 송신 소요시간 timer. sender가 측정한 밀리초를 기록한다.
- `flowhook.deliveries`: DB의 PENDING/PROCESSING/RETRY_WAIT/SUCCEEDED/DEAD별 행 수 gauge. 조회할 때만 상태별 count를 수행한다. 각 SQL 제한2초, DB 오류는 가짜0 대신 NaN이다. 별도 polling scheduler나 인프라는 없다.

태그에 API키/본문/URL/프로젝트ID/전달ID를 넣지 않는다. 상태 gauge는 프로젝트별이 아닌 전체 DB 집계다. scrape당5개 count 쿼리이므로 대규모 DB에는 집계 비용을 다시 검토해야 한다. SQL timeout은 풀 연결 대기시간의 상한까지 줄이지 않는다.

counter의 SUCCESS는 DB 완료 저장 성공을 뜻하지 않는다. HTTP 이후 lease가 만료되거나 DB 저장이 실패하면 SUCCESS 관측 counter가 증가해도 durable status는 PROCESSING일 수 있다. 프로세스 중단 직전에는 counter 자체가 소실될 수도 있다. DB 이력/상태가 복구와 감사의 근거이며 메트릭은 프로세스별 관측값이다. timer는 대기열 지연이나 최종 완료까지의 시간이 아니다.

## 검증 상태

구현 완료. 상위 작업이 실행한 `test receiverCheck assemble`의 실제 XML에서 `DeliveryMetricsTest`3개, 실패·오류·스킵0개를 확인했다(2026-11-18T03:45:36Z). 실제 PostgreSQL/HTTP를 통해 정상 송신 counter/timer/gauge, HTTP성공 후 lease만료 시 관측/DB 상태의 차이, 임의 outcome이 새 태그를 만들지 않음을 검증했다. 별도 Gradle 중복 실행은 하지 않았다.

`scripts/load-check.py`의 Python 구문 분석과 nearest-rank percentile 자체 확인(빈 표본/중앙값/20개 표본p95)은 성공했다. 인프라 작업이 실행한 실제 격리 Compose 환경에서 `--allow-isolated-load --events 25 --wait-seconds 90`이 PASS 보고서를 기록했다(2026-11-18T03:53:35Z). [원본 JSON](../experiments/load-observed.json)의 실제 관측은 다음과 같다.

- 순차 요청(concurrency1) 25개: HTTP202 25건, 최종 SUCCEEDED25건, 관측 SUCCESS counter 증가25.
- 접수 시간25표본: p50 10.620ms, p95 12.173ms.
- 관측 완료 시간25표본: p50 1709.268ms, p95 3173.171ms. 0.5초 polling 지연이 포함된다.
- 전체 실행3.579초(정리 HTTP 포함). 자신이 만든 endpoint 비활성화와 API키 폐기를 모두 확인했다.

이 수치는 일회용 로컬 앱/DB/수신기의 작은 실행 관측이다. 용량 산정·운영p95·대규모 부하 결과로 확대하지 않는다. 전체 Compose 자원 정리는 실행한 인프라 작업의 기록에 따른다.

## 합성 실행 방법

다른 앱과 데이터를 공유하지 않는 일회용 환경을 먼저 준비한다. `LOAD_BASE_URL`에는 loopback의 명시한 http origin/port, `LOAD_ADMIN_PASSWORD`에는 해당 일회용 앱의 비밀번호, `LOAD_RECEIVER_URL`에는 해당 앱이 허용하는 `http://127.0.0.1:포트/webhooks` 또는 격리 Compose의 정확한 `http://receiver:9090/webhooks`를 설정한다. 일반 외부 URL은 허용하지 않는다. 사용자 인증 파일을 자동 탐색하지 않는다. 값은 로그/보고서에 출력하지 않는다.

저장소 루트에서 `python3 scripts/load-check.py --allow-isolated-load --events 25 --wait-seconds 90`을 실행한다. 이 명령은 실제 DB 데이터를 생성한다. 명시적 안전 플래그, loopback origin, 고유 프로젝트로 대상을 제한하며 다른 origin으로 redirect를 따라가지 않는다. 세션+CSRF 로그인 후 새 프로젝트/endpoint/API키를 만들고 순차 요청(concurrency1)으로 최대100개 합성 이벤트만 접수한다. 0.5초 간격으로 제한된 시간 동안 결과를 조회한다. 종료 시 자신이 만든 endpoint를 비활성화하고 키를 폐기한다. 프로젝트/이벤트/전달 이력은 검토용으로 보존하므로 격리 환경 전체 정리는 호출자가 수행한다.

성공 조건은 접수202와 이벤트당 전달1개, 전체SUCCEEDED, 성공 관측 counter 증가다. [관측 JSON](../experiments/load-observed.json)에 접수 HTTP별 건수, 최종 상태별 건수, counter 증가분, 접수/관측 완료 시간의 표본 수와 p50/p95, 정리 결과를 기록한다. 완료 시간에는0.5초 polling 지연이 포함된다. percentile은 작은 실제 표본의 nearest-rank이며 용량/운영 SLO를 뜻하지 않는다. 실패 보고서도 FAIL로 남기고 종료코드1을 반환한다.

## 학습과 다음 작업

counter/timer는 프로세스 관측, gauge는 조회 시점의 DB 상태라는 차이를 설명할 수 있어야 한다. 작은 과제: HTTP 응답을 성공시킨 뒤 lease를 만료시키는 테스트를 읽고 왜 counter SUCCESS1과 DB PROCESSING1이 동시에 맞는지 설명한다. 그다음 HTTP500 수신기를 써서 HTTP_ERROR counter와 RETRY_WAIT gauge가 함께 늘어나는지 별도 격리 환경에서 확인한다.

Grafana/운영 알림/대규모 부하·분산 percentile·실제 유료 서버는 추가하지 않는다. 커밋·푸시·배포는 하지 않았다.

공식 학습 근거: [Micrometer Counter](https://docs.micrometer.io/micrometer/reference/concepts/counters.html), [Timer](https://docs.micrometer.io/micrometer/reference/concepts/timers.html), [Gauge](https://docs.micrometer.io/micrometer/reference/concepts/gauges.html). Timer도 자체 count를 제공하므로 명시한 attempt counter와 duration timer의 count를 서로 더하면 안 된다. 이번 작업은 요청한 별도 attempt 이름을 제공하기 위해 counter를 유지한다.

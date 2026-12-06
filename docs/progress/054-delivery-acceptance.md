# 054 — 다중 대상 실패 격리·중지/재개 인수 근거

2026-12-05. 사용자 “ㅇㅇ 계속 해봐”에 따라 STATUS/053, 초기 인수표, AC-05/07/08/17과 기존 Worker/API 테스트를 대조했다. 이번 작은 범위는 제품 기능 추가가 아니라 빠진 결합 검증이다. 이전 전체196개 성공 기록과 이번 실행을 구분한다.

## 계획·변경 전 기준

- AC-05는 endpoint별 생성 근거만 있고 같은 이벤트의 한 대상 실패/다른 대상 성공·재시도0을 묶은 검사가 없었다.
- AC-07은 paused retry 필드 보존 근거는 있으나 실제 in-flight 호출 중지→종료→보류→재개 결합이 없었다.
- AC-17은 기존 검사가 retry 시각을 SQL로 당겨 정확한 500→500→200/실제 jitter 대기 근거가 부족했다.

DeliveryWorkerTest의 실제 스케줄러/loopback/격리 PostgreSQL 패턴을 재사용한다. 새 앱·수신기 추상화나 제품 기능을 늘리지 않는다. 한 대상 실패는 테스트 receiver의 query별 분리로 주입한다. 스케줄을 당기거나 허용조건을 완화하지 않는다. RetryPolicy spy는 real method를 그대로 호출해 선택 jitter 값을 관측만 한다. 저장·스케줄링 오버헤드와 선택 대기를 구분하고 DB started_at이 이전 due 이전이 아닌지 확인한다. 제품 변경이 없는 근거 보완이므로 실패를 만들기 위해 제품 코드를 망가뜨리는 RED 단계는 없다. 실제 실패가 생기면 원본과 원인을 기록한다.

실행·결과·한계는 아래에 추가한다. 커밋/푸시/배포/원격·인증 설정 변경은 하지 않는다.

## 구현·실제 결과

제품 코드는 변경하지 않았다. DeliveryWorkerTest에 두 결합 검사와 테스트 수신기의 선택적 실패 주입·비밀 없는 단계별 관측을 추가했다. 실제 스케줄러가 한 이벤트의 두 endpoint를 처리하게 하고 실패 대상만500→500→200으로 응답했다. 성공 대상은 최초1시도/재시도0, 실패 대상은3시도 후 성공했다. 다음 시도의 DB started_at이 저장된 due보다 빠르지 않은지 검사했다. 실제 선택 jitter는 이번 최종 실행에서4356ms/9732ms이며 각각 명세의4~6초/8~12초 안이다. 선택 대기·DB 저장 시각 차이·스케줄러 지연을 [집계](../experiments/acceptance-delivery/summary.json)에 별도 값/계산식으로 기록했다. 이는 두 샘플의 정책 검증이지 분포/운영SLA 측정이 아니다.

중지 검사는 실제500으로 RETRY_WAIT를 만든 뒤 다음 HTTP 호출을 gate로 진행 중 상태에 두고 추가 PENDING 작업을 접수했다. PATCH로 중지하고 진행 중 호출만 완료시켰다. 중지 중 새 이벤트의 matchedDeliveryCount=0과 재개 후 같은 요청의 소급 생성0을 API/DB로 확인했다. 실제 due가 지난 뒤 별도 probe를 끝내는 스케줄러 pass에서도 retry의 상태/시도 수/예약 시각과 pending의0시도가 유지됐다. 재개 후 기존 retry/pending 작업을 처리했고 진행 중이던 성공 작업은 다시 보내지 않았다.

## 리뷰 보완·검증 범위

초기 표적2개와 worker 전체 검사는 성공했지만, 독립 리뷰에서 “두 pass만 기다리면 아직 due 이전일 수 있다”는 AC-07 근거 공백을 발견했다. DB clock이 원래 due에 도달한 뒤 새 probe가 완료될 때까지 중지를 유지하도록 강화했다. 날짜를 당기거나 정책을 바꾸지 않았다. 재리뷰에서 추가 구체적 결함 없음(리뷰어는 테스트를 직접 실행하지 않음).

최종 `./scripts/backend.sh test --tests 'dev.flowhook.deliveries.DeliveryWorkerTest'`: exit0 / BUILD SUCCESSFUL, **JUnit10개(신규2개 포함), 실패/오류/건너뜀0**, test task 새 실행. [최종 출력](../experiments/acceptance-delivery/final-worker.txt)·[최종 XML](../experiments/acceptance-delivery/final-xml/)·[실제 단계별 관측](../experiments/acceptance-delivery/finalWorker-observations.json)·[조건/집계](../experiments/acceptance-delivery/summary.json). 초기 표적/첫 worker 실행 원본도 덮어쓰지 않았다. 전체 앱 suite는 재실행하지 않았으며 기존196개 결과를 새 전체198개 통과로 표현하지 않는다. diff 공백 검사 성공.

중간 보고에서 annotation grep가 @Testcontainers도 세어 worker11개로 잘못 말했다. XML은 실제10개였으며 후처리 예상 개수 assertion도 이 때문에 실패했다. [집계 오류 기록](../experiments/acceptance-delivery/aggregation-error.txt)을 보존하고 XML 기준으로 수정했다. 제품 테스트 실패가 아니며 테스트를 재실행하거나 인수조건을 완화한 것이 아니다.

## 조건·책임·학습·다음

Java21/격리 PostgreSQL17/한 앱의 실제 local-profile worker와 loopback HttpServer다. receiver는 같은 포트의 query별로 두 endpoint 응답을 분리한다. 보호키/receiver 다중 VM·공개HTTPS·새 endpoint 키 경로의 재검증은 이번 범위가 아니다. 새 검사의 clock·RetryPolicy는 실제이며 spy는 real method를 호출해 결정값만 관측한다. probe는 기존 SQL fixture로 만드는 독립 작업이며 이벤트 API fanout이 아니다. polling25ms와 scheduler1초 tick의 지연을 대기 정책 자체와 구분한다. 성능 개선/운영 인수 완료는 주장하지 않는다.

학습: endpoint별 delivery 실패 격리, retry jitter와 스케줄러 lateness 구분, in-flight와 pending의 중지 의미, due 이후까지 관찰해야 하는 이유를 다뤘다. 작은 과제: 중지 검사를 due 전에 끝내면 어떤 잘못된 구현이 통과할 수 있는지 설명하기. 다음 작은 작업은 AC-03/31의 비밀 비노출·한 전달 추적 근거 확인이다. 원격/계정/인증 설정·커밋/푸시/배포는 변경하지 않았다. 임시 테스트 DB/HTTP 수신기는 해당 test lifecycle에서 정리했다.

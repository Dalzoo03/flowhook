# 056 — 서명키 작업과 인수 보완 기록 통합

2026-12-05. 사용자 요청: “일단 지금까지 한 것은 다 기록하고 진행상황을 알려달라”. 제품 코드를 더 구현하지 않고 기존 기록·실행 원본·작업 폴더를 확인했다.

## 기록한 결정과 실제 작업

| 단계 | 변경 이유·결과 | 근거 |
|---|---|---|
| 설계·사용자 결정 | 대칭키 암호 학습을 키 저장 보호에 연결. 신규 endpoint는 키 등록 후 활성화하는① 선택 | [046](046-endpoint-signing-key-design.md), [설계](../design/ENDPOINT_SIGNING_KEYS.md) |
| 범위 분리 | 호환 A를 먼저 준비한 뒤 신규 발급/기존 전환 B로 진행 | [047](047-signing-key-compatibility-plan.md), [A 계획](../superpowers/plans/2026-12-03-signing-key-compatibility.md) |
| A1 | V9·AES-GCM·nonce/AAD·보호 저장과 데이터 보존 | [048](048-signing-key-a1.md), [원본](../experiments/a1-signing/summary.json) |
| A2 | delivery 키 참조 고정·개별 서명·legacy, 보호키 오배포 차단 | [049](049-signing-key-a2.md), [원본](../experiments/a2-signing/summary.json) |
| A3a | key ID별 receiver 검증과 수신기 재시작 멱등성 | [050](050-receiver-signing-keys.md), [원본](../experiments/a3-receiver/summary.json) |
| A3b | 분리 읽기 전용 키 볼륨, 이미지 호환 하한, 실제 로컬 장애 복구/다운그레이드 차단 | [051](051-signing-deployment-compatibility.md), [원본](../experiments/a3-deployment/summary.json) |
| B1 | 최초 키/no-store·비활성 생성·콘솔 등록 후 활성화, 늦은 응답의 비밀 표시 방어 | [052](052-endpoint-key-issuance.md), [원본](../experiments/b1-issuance/summary.json), [B1 계획](../superpowers/plans/2026-12-05-endpoint-key-issuance.md) |
| B2 | 현재 전달 유지·새 키 준비/명시 전환/분실 재준비, 설정 수정 직렬화·별도 전환 gate | [053](053-endpoint-key-cutover.md), [원본](../experiments/b2-cutover/summary.json), [B2 계획](../superpowers/plans/2026-12-05-endpoint-key-cutover.md) |
| 인수 보완 | AC-05/07/08/17 실제 worker/HTTP/DB 결합 검사 | [054](054-delivery-acceptance.md), [원본](../experiments/acceptance-delivery/summary.json) |

운영·실패 복구 책임과 정상 전환/유출 사고의 차이는 [키 이전 절차](../ENDPOINT_KEY_MIGRATION.md)에 남겼다. 관련 기능 명세·인수표·인프라/receiver 안내·CI verify도 해당 구현에 맞춰 수정돼 있다.

## 이번 문서 정리

기존 STATUS는 상단에2026-12-01 미구현 판정과 하단 최신 완료 기록이 함께 있어 혼동 가능했다. [055](055-status-before-consolidation.md)에 원문을 그대로 보존하고 [현재 STATUS](../STATUS.md)를 현재 판정부터 읽히도록 통합했다. 기존 progress의 당시 상태·실패·미측정 표현은 고치지 않았다. 2026-12-01 PROJECT_REVIEW에도 최신 상태 링크만 추가하고 과거 검토 본문은 유지했다.

모든 단계의 progress046~054·JSON 요약·원본 링크를 점검했다. [기록 점검 원본](../experiments/2026-12-05-record-review.json)은 각 요약의 hash/경로와 마지막 전체/최신 범위 검증 결과를 보존한다. 새 테스트를 실행한 것으로 보고하지 않는다.

## 검증 결과와 범위 구분

- 마지막 전체 JUnit196개 성공은 B2 최종 실행이다.
- 이후 신규2개를 포함한 worker10개가 별도 실행됐다. 전체198개 새 성공으로 합산하지 않는다.
- Node UI10개, 배포 관련 Python28개·실제 로컬 Docker/registry·합성 브라우저 검증은 해당 단계 원본을 따른다.
- Docker 초기화 실패, 잘못된 fixture 권한, 보호키 오배포·늦은 UI 응답 문제, 보고서 덮어쓰기/집계 오류 및 수정 근거는 해당 progress와 실패 원본에 보존했다.

이번 문서 작업의 확인은 JSON 읽기/수치 대조·로컬 문서 링크·diff 공백 검사다. 앱 성능 측정은 해당 없고 원격 서버/비용/청구·새 테스트는 미실시다. 정적 확인 실제 결과는 아래에 덧붙인다.

## 현재 상태와 남은 일

현재 `dev`의 기준 HEAD1f1ce66 위에 미커밋/미추적 변경이 남아 있다. 사용자 요청 없이 커밋·푸시·배포·운영 계정/인증 설정을 바꾸지 않았다. “기록”은 로컬 파일 보존이며 Git 커밋/외부 백업 완료와 구분한다.

서명키 A1~B2는 로컬 구현·검증 완료이나 두 VM rollout/실제 키 공급/운영 전환은 미실시다. 현재 클라우드가 정상이라는 새 확인은 없다. 남은 우선순위는 로그 비밀 비노출·추적, 나머지 인수 공백, 실제 운영 이전, 공개 HTTPS·도메인,100개 작업 종료/복구·사용자 실습·시연이다. 전체 V1 인수/학습 숙련 완료를 주장하지 않는다.

학습 기록: HMAC과 AES·해시의 역할, nonce/AAD, 보호키와 endpoint 키 분리, 키 고정 참조, 비동기 UI 경계, 프로젝트 잠금/롤링 배포, retry 시각과 스케줄러 지연을 구분하는 검증을 남겼다. 사용자 직접 이해·재현은 별도 확인한다. 다음 구현/검증을 새로 시작하지 않고 이번 요청은 기록 정리와 현황 보고로 끝낸다.

## 실제 정적 확인 결과

기존 JSON 요약이 모두 읽혔고 최신 전체/범위 결과를 보존된 JUnit XML에서 다시 합산해196개/10개 및 실패·오류·건너뜀0과 일치함을 확인했다. Node10개·Python28개 원본 출력도 대조했다. 현재 STATUS/056/PROJECT_REVIEW의 로컬 링크는 존재하며 diff 공백 검사도 성공했다. [점검 원본](../experiments/2026-12-05-record-review.json)에 경로·hash·검사 시각을 남겼다. 이는 원본 읽기/정적 확인이며 테스트·원격 확인의 재실행이 아니다.

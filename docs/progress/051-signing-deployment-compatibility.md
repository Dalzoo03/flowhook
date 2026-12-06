# 051 — A3b 분리 마운트와 배포 호환 하한

2026-12-05. 자율 진행 요청에 따라 050 이후 A3b를 구현했다. STATUS/050·계획과 Dockerfile/compose·local/Azure 배포 도구·호출 payload·기존 Python/스모크 도구를 확인했다. 원격 배포는 수행하지 않는다.

## 기준·대안·선택

기존 manifest는 공통키 볼륨만 공유했고, 배포 스크립트는 key ID를 모르는 과거 이미지로도 복귀할 수 있었다. [RED](../experiments/a3-deployment/red.txt): Python22개 중 새 기대 조건6개 실패로 하한 보존/후보·rollback 차단 부재를 재현했다. 이미지 라벨만 보는 대안은 컨테이너 삭제 후 하한을 잃어 제외하고, 환경별 영구 하한 파일과 현재 이미지 계약을 함께 확인한다(이론 비교, 운영 성능 미측정).

## 변경

- Docker runtime에 dev.flowhook.signing-keys=1 라벨 및 UID10001 소유 디렉터리. 앱 보호키·receiver 키는 별도 named volume, read-only 마운트. 기존 공통키 볼륨은 유지.
- deploy-demo/deploy-azure는 pull 후 후보 실행 전에 이미지 쌍 호환성을 검사한다. 성공한 호환 배포의 하한 파일을 보존하고, 실패 rollback 대상도 검사한다. 최초 A 배포 실패 때만 하한 전 기존 legacy 복귀 허용.
- 로컬 상태는 DEMO_STATE_DIR(기본 .local/deploy-state)/project, Azure는 DEPLOY_DIR/.endpoint-signing-compatible. DB·볼륨 복원/새 호스트 이전 시 함께 복원해야 한다. 새 호스트에서 DB를 읽어 자동 추론하지 않는다. 직접 Docker 실행으로 우회하거나 marker를 삭제하면 안전성을 보장하지 못한다. 운영자 책임을 README/AZURE에 명시.
- container-smoke는 실컨테이너 mount read-only/분리·label 검사 추가. deploy-smoke는 사용자 기존 lab 이미지를 재사용하지 않고 자체 이름의 소스 빌드·로컬 registry·DB만 사용하며, 실제 crashing update rollback과 label0 downgrade의 선점 전 차단을 검사한다.

## 검증·실패 보존

Python 전체28개 성공: [출력](../experiments/a3-deployment/python-tests.txt). 실제 격리 Compose 앱/receiver 이미지 빌드, UID/분리 read-only mount/label/로그인·CSRF/legacy 서명 전달/수신 업무 반영 및 합성 load 검사 성공: [원본](../experiments/a3-deployment/container-smoke.txt), [load 원본](../experiments/a3-deployment/load.json). 이 스모크는 새 키 발급을 검증하지 않는다.

기존 container-smoke가 고정 load-observed.json을 덮어쓰는 문제를 발견했다. 실행 전 해당 파일은 clean이었으므로 새 결과를 위 경로에 보존하고 HEAD 원본을 복원해 과거 기록을 유지했다. 두 스모크 도구 모두 이후 실행별 exclusive 디렉터리를 사용하도록 수정했다. container-smoke의 보고 경로 수정 후 전체 스모크는 재실행하지 않고 py_compile로 검사했으며 경로 변경을 실측 성공과 혼동하지 않는다.

첫 로컬 registry 실험 [로그](../experiments/a3-deployment/actual-rollback.txt)·[원본](../experiments/flowhook-deploy-dc876971/deployment.json)은 실제 rollback/DB·볼륨 보존 성공. 추가 [downgrade 실험](../experiments/a3-deployment/actual-rollback-floor.txt)·[원본](../experiments/flowhook-deploy-7b374828/deployment.json)은 label0 후보를 컨테이너 변경 전에 거절했다. 두 초기 report의 receiverImageId는 기존 helper가 남긴 lab 이미지 참조로 실제 새 receiver 식별 근거로 쓰지 않는다. 도구가 해당 필드를 자체 소스 빌드 이미지로 기록하고 과거 host jar를 덮어씌우지 않도록 정리한 뒤 최종 실험을 다시 수행한다. 앞선 원본은 보존한다.

독립 리뷰에서 shell/구성/rollback의 추가 구체적 결함 없음. 리뷰어는 실행하지 않았다. 하한 파일/DB 복원 책임은 남는다. bash -n, py_compile, diff 공백 검사 성공. Azure 제어 흐름은 fake Docker 검증이며 실제 Azure 성공으로 주장하지 않는다.

## 학습·다음

최소 권한 마운트, 스키마와 이미지 rollback 호환성, persistent floor와 새 호스트 복원, 가짜 명령 검사와 실제 장애 주입의 차이, 측정 원본을 덮어쓰지 않는 방법을 다뤘다. 작은 과제: A 이전 이미지로 복귀하면 왜 delivery 데이터가 남아 있어도 서명이 깨지는지 설명하기.

다음은 B1 신규 endpoint의 키 최초 발급·비활성 생성과 활성화 경로다. 실제 두 VM 배포 성공·보호키 공급·모든 구버전 worker 종료 확인 전에는 신규 키 발급을 운영에서 열지 않는다. 원격/계정/인증 설정 변경·커밋/푸시·배포는 하지 않았다. 최종 로컬 실험은 아래에 기록한다.

## 최종 로컬 registry 실험

[최종 출력](../experiments/a3-deployment/actual-final.txt)·[최종 원본](../experiments/flowhook-deploy-4848196d/deployment.json): 자체 소스 빌드의 앱/receiver immutable digest 배포, crashing compatible app 복구, DB probe/볼륨 보존, label0 downgrade의 컨테이너 교체 전 거절, 하한 파일 보존, 자체 registry/Compose 자원 정리 모두 성공(exit0). 이번 report는 실제 사용한 receiver 이미지 ID와 UTC recordedAt을 보존한다. [통합 조건/근거](../experiments/a3-deployment/summary.json). 실제 Azure 복구 실험은 아니다. A3 계획의 로컬 구현/검증/운영 전제 기록 항목을 완료 표시했다.

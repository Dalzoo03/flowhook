# Kubernetes 로컬 학습 실험

기록일: 2026-11-18. 서비스 본체를 Kubernetes 운영으로 전환한 것이 아니라, 사용자가 승인한 독립 학습 실험이다.

## 구현

`experiments/kubernetes/lab.yaml`은 PostgreSQL1개, receiver1개, app2개와 내부 ClusterIP Service를 만든다.
앱은 readiness(DB 포함)/liveness(DB 제외)/startup HTTP probe를 사용하고 수신기는 TCP probe를 사용한다.
앱/수신기는 UID10001, 합성 비밀번호/서명키는 Secret 환경변수다. DB는 public과 demo_receiver 스키마를 분리한다.
[kind v0.33.0 공식 릴리스](https://github.com/kubernetes-sigs/kind/releases/tag/v0.33.0)의 darwin-arm64 바이너리와 공식 SHA256 파일을 대조해 `.local/tools/kind`에 설치했다.
설치된 kubectl1.34.1과 minor 버전을 맞추기 위해 같은 릴리스가 제공하는 kindest/node1.34.11 SHA256 digest를 고정했다.

`run.py`는 무작위 별도 kind 클러스터, 임시 kubeconfig를 사용하며 모든 kubectl 명령에 경로를 명시한다.
기존 kubeconfig·사용자 클러스터·사용자 DB/컨테이너를 조작하지 않는다. 마지막에 자신의 클러스터만 삭제한다.

## 실제 검증

실행 환경: Docker29.1.3/Compose5.0.1, kind0.33.0, kubectl1.34.1, Kubernetes node1.34.11, linux/arm64 이미지.

- kind 공식 바이너리 SHA256 대조 성공.
- runner Python 구문 검사, YAML7개 리소스 파싱 및 app replicas2 구성 검사 성공.
- 첫 별도 kind 클러스터 생성 성공. Docker Desktop의 다중 플랫폼 이미지 인덱스가 포함한 미다운로드 digest 때문에 기본 kind load docker-image가 실패해 그 클러스터를 정리했다.
- runner를 실제 Docker 서버 플랫폼만 docker image save --platform으로 내보내는 임시 archive 로딩으로 바꿨다. 플랫폼 한정 archive 로딩과 PostgreSQL/receiver/app2개 Ready까지 성공했다.
- 두 번째 실험에서 postmaster PID1만 정지하면 이미 연결된 PostgreSQL backend 프로세스는 계속 응답해 app readiness가 내려가지 않았다. 이를 앱 오류로 보지 않고 장애 주입 설계를 수정했다. lab DB의 모든 postgres 프로세스를 정지/재개하고 JDBC connectTimeout3초/socketTimeout5초를 명시해 연결/응답 대기를 제한한다. 
- 최종 격리 실행(flowhook-lab-6eb5cebd) 성공: PostgreSQL/receiver/app2개 Ready, startup/readiness probe 통과.
- DB 모든 postgres 프로세스를 일시 정지하자 app2개 모두 unready, readiness503이 됐지만 liveness200과 기존 재시작 횟수를 유지했다. 재개 후 readiness가 회복됐다.
- app Pod 하나를 실제 삭제하고 새 UID의 Pod 생성 및 2개 Ready 복구를 확인했다.
- 존재하지 않는 app 이미지로 rollout을 시도해 실패를 확인한 뒤 rollout undo를 실행했다. 원래 이미지와 2개 Ready로 회복됐다.
- 이전 실패 실험 두 개와 최종 실험의 자신의 kind 클러스터/임시 kubeconfig/이미지 archive를 모두 정리했다. 사용자 kubeconfig는 읽거나 바꾸지 않았다.

## 한계와 학습

replicas2는 앱 프로세스 두 개이며 단일 kind 노드/단일 PostgreSQL의 고가용성을 뜻하지 않는다.
PostgreSQL emptyDir은 DB Pod가 삭제되면 데이터가 사라진다. 실습용 임시 저장소이며 실데이터를 넣지 않는다.
TCP probe는 수신기 포트 수신 가능만 확인한다. 서명 검증과 DB 업무 반영은 별도 Compose HTTP 통합 검증의 대상이다.
Secret은 base64로 표현할 뿐 암호화 저장 자체를 보장하지 않는다. 이 실습은 합성 비밀만 사용한다.
운영 TLS/Ingress/NetworkPolicy/백업복구/다중 노드/원격 CD/비용은 검증하지 않았다.

작은 실습: PostgreSQL postmaster만 정지할 때 기존 backend 연결이 유지되는 이유, Pod UID가 달라져도 Deployment 이름과 Service 주소가 유지되는 이유, readiness 실패와 liveness 실패의 차이를 설명해 본다.
다음은 배포 대상 결정 후에만 영속 저장/보안/운영 복구 요구사항을 추가한다.

# 로컬 Kubernetes 실험

실서비스 배포가 아닌 단일 노드 kind 실습이다. 외부 IP/Ingress/클라우드 자원을 만들지 않는다.
Docker Desktop(`docker image save --platform` 지원), kubectl, kind가 필요하다. kind는 PATH 또는 Git 제외 `.local/tools/kind`에서 찾는다.

프로젝트 루트에서:

```sh
docker build --target app -f backend/Dockerfile -t flowhook-app:lab .
docker build --target receiver -f backend/Dockerfile -t flowhook-receiver:lab .
docker pull postgres:17-bookworm
python3 experiments/kubernetes/run.py
```

Docker 서버 플랫폼에 맞춘 임시 이미지 archive를 만들어 다중 플랫폼 인덱스의 미다운로드 digest 문제를 피한다.
runner는 무작위 이름의 별도 클러스터와 임시 kubeconfig를 만들고 모든 kubectl 명령에 그 경로를 명시한다.
기존 컨텍스트는 읽거나 바꾸지 않는다. 비밀번호/서명키는 합성 랜덤 값으로 Secret에 전달하고 출력하지 않는다.
PostgreSQL은 public(앱)과 demo_receiver(수신기) 스키마를 분리한다. 두 app은 DB 세션을 공유한다.
app/receiver는 UID10001로 실행한다. Secret의 서명키를 환경 변수로 제공하므로 읽기 전용 Secret 파일을 쓰기 모드로 여는 문제가 없다.

실행 순서: 이미지 로드 → PostgreSQL/수신기/앱2개 Ready → app Pod 하나 삭제·자동 복구 → 존재하지 않는 이미지 rollout 실패 → undo·복구 → 자기 클러스터 삭제.
실제 실행 결과는 [실험 기록](../../docs/experiments/kubernetes.md)에 남긴다.

제한: PostgreSQL emptyDir은 Pod 삭제 시 데이터가 사라지는 실습용 저장소다. DB 백업/복구, HA, TLS, Ingress, NetworkPolicy, Secret 암호화, 다중 노드, 실제 원격 CD는 검증하지 않는다.
프로세스를 강제 종료해 cleanup이 실행되지 않으면 출력된 자신의 클러스터 이름만 `kind delete cluster --name <이름> --kubeconfig <임시경로>`로 정리한다.

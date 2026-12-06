# 로컬 컨테이너와 CD 준비

앱/수신기는 루트 build context의 `backend/Dockerfile`을 공유하며 target만 다르다.
빌드 단계만 JDK/Gradle을 쓰고 런타임은 Java21 JRE, UID/GID10001이다. `.dockerignore`가 `.env`, `.local`, Git 이력과 로컬 빌드 산출물을 제외한다.

기존 `docker compose --profile db up -d`와 `postgres-data` 구성은 유지한다.
`--profile app`은 demo 앱/수신기/DB를 실행한다. 관리자 비밀번호는 `FLOWHOOK_ADMIN_PASSWORD`를 제공하거나 앱이 런타임 볼륨의 `.local/admin-password`에 생성한다.
앱은 `127.0.0.1:${APP_PORT:-8080}`, DB는 기존 `127.0.0.1:${POSTGRES_PORT:-5433}`에서만 노출되며 수신기는 내부 네트워크 전용이다.
앱/수신기의 첫 시작은 UID10001 소유 named volume `/app/.local`에 비공개 서명키를 생성해 공유한다.
새 DB로 실험하려면 기존 프로젝트와 다른 `--project-name`을 사용한다. 기존 사용자 데이터에 `down -v`를 실행하지 않는다.

```sh
# 기존 .env를 읽지 않는 격리 검증. 비밀번호는 환경으로 제공한다.
python3 scripts/container-smoke.py
```

`.github/workflows/image-publish.yml`은 수동 실행만 제공한다. 기본값은 이미지 빌드이며 게시하지 않는다.
원격 배포 대상이 정해진 뒤에만 GitHub `demo` environment의 승인 규칙을 설정하고 다음을 준비한다.

| 종류 | 이름 | 내용 |
| --- | --- | --- |
| environment variable | DEMO_REGISTRY | 이미지 저장소 호스트 |
| environment variable | DEMO_IMAGE_NAMESPACE | 저장소 경로/소유자 |
| environment secret | DEMO_REGISTRY_USER | 게시 전용 계정 |
| environment secret | DEMO_REGISTRY_TOKEN | 해당 저장소 최소 쓰기 권한 토큰 |

`publish=true`인 명시적 수동 실행에서만 설정 누락을 검사하고 commit SHA 태그 두 개를 게시한다.
이 워크플로는 서버/클러스터를 만들거나 배포하지 않는다. 현재 원격 워크플로 실행·이미지 게시·계정 설정은 수행하지 않았다.
실제 서비스 CD에는 배포 대상, TLS/도메인, DB/백업, 비밀 관리, rollback, 비용 결정을 먼저 구체화해야 한다.
Kubernetes 학습은 [별도 로컬 실험](../experiments/kubernetes/README.md)을 따른다.

## 배포와 rollback 순서(준비 문서, 원격 실행 안 함)

배포 대상이 정해지면 그 호스트에서 이 저장소를 준비하고 Java21 이미지가 지원하는 아키텍처인지 확인한다.
등록된 이미지의 digest 두 개와 해당 프로젝트의 DB 비밀번호를 환경으로 제공한다. 비밀번호를 명령 이력/문서에 적지 않는다.
서버 주소·TLS·승인 환경·백업과 비용을 결정하기 전에는 이 절을 실행하지 않는다.

```sh
# 아래 환경변수는 운영자가 해당 호스트에서 제공한다.
# DEMO_PROJECT: 이 데모만 사용하는 명시적인 Compose 프로젝트 이름
# POSTGRES_PASSWORD: 해당 프로젝트의 기존 DB 비밀번호
# APP_PORT / POSTGRES_PORT: 비어 있는 호스트 loopback 포트
# FLOWHOOK_ADMIN_PASSWORD: 첫 DB 부트스트랩 때만 제공하거나 private file 자동 생성을 사용

# GitHub 게시 결과에서 확인한 실제 digest를 사용한다(latest 태그는 거절한다).
scripts/deploy-demo.sh \
  "$DEMO_REGISTRY/$DEMO_IMAGE_NAMESPACE/flowhook-app@$APP_DIGEST" \
  "$DEMO_REGISTRY/$DEMO_IMAGE_NAMESPACE/flowhook-receiver@$RECEIVER_DIGEST"
```

스크립트는 설정 검사 → 현재 app/receiver 이미지 참조 기록(메모리) → 새 이미지 pull → app/receiver 갱신 → loopback readiness 확인 순서로 동작한다.
새 버전이 준비되지 않으면 이전 두 이미지를 로컬 캐시에서 다시 실행하고 준비 상태를 확인한 뒤 실패 종료한다.
첫 배포에는 이전 이미지가 없으므로 실패 상태를 보존하고 운영자가 해당 프로젝트만 조사한다.
수동 rollback도 이전에 기록한 두 digest로 같은 명령을 다시 실행한다. `down -v`나 사용자 DB 삭제는 수행하지 않는다.

이 명령은 앱 이미지 rollback만 제공한다. DB를 과거 스키마로 되돌리지 않는다. 새 Flyway migration의 이전 버전 호환성과 백업 복구는 실제 배포 전에 확인해야 한다.
현재는 shell 구문과 누락/변경 가능한 이미지 태그 거절만 실행 검증했다. registry pull·원격 배포·이 스크립트의 실제 rollback은 미실행이다.
별도 Kubernetes 실험의 잘못된 이미지 rollout/undo 결과와 실서비스 rollback 보장은 구분한다.

## 배포 스크립트 자체 검사

`python3 scripts/tests/test_deploy_demo.py`로8개제어흐름검사를실행한다. Docker/curl/sleep을대체하므로컨테이너·registry·개인설정을접근하지않는다. 앱/수신기종료,잘못된포트,준비대기,pull실패,rollback성공/실패를검사한다. ready는해당프로젝트컨테이너실행·정확한포트·UP응답을함께요구한다. 실제Compose/registry배포검증과는구분한다. [.github/workflows/deployment-check.yml](../.github/workflows/deployment-check.yml)이관련변경시실행하도록준비했다.

## 실제 로컬 배포·복구 실험

루트에서현재JAR를assemble하고 `flowhook-app:lab`/`flowhook-receiver:lab` 이미지를준비한다. 없으면각각 `docker build --target app -f backend/Dockerfile -t flowhook-app:lab .`, `docker build --target receiver -f backend/Dockerfile -t flowhook-receiver:lab .`로만든다. 공식 `registry:2` 이미지도사용한다.

`python3 scripts/deploy-smoke.py --allow-isolated-deployment`는로컬registry와별도Compose에서정상digest배포→즉시종료이미지교체→실패감지/이전digest복구→DBmarker/서명볼륨/readiness를검증한다. `.env`를읽지않고합성비밀번호를사용한다. 종료시자신의자원만정리하고 docs/experiments/deployment-observed.json에결과를쓴다. 실제원격배포·무중단·스키마rollback검증은아니다. 2026-11-24실제성공근거는 [029](../docs/progress/029-real-deployment-recovery.md)에있다.

### 키 저장소와 배포 호환 하한

앱 보호키와 receiver 키는 각각 protection-data와 receiver-key-data 읽기 전용 볼륨으로 분리한다. 공통키 볼륨은 과거 전달 때문에 유지한다. 새 key ID를 실제 사용하기 전 두 receiver 등록/재시작과 두 앱 검증값 일치가 필요하다.

로컬 deploy-demo.sh는 `${DEMO_STATE_DIR:-.local/deploy-state}/<DEMO_PROJECT>/endpoint-signing-compatible`에 성공한 호환 배포의 하한을 보존한다. 상태 디렉터리는 해당 데모 DB/볼륨과 함께 백업·복원하고 이후 삭제하지 않는다. 하한 또는 현재 호환 이미지가 있으면 후보/rollback 모두 `dev.flowhook.signing-keys=1`이어야 한다. 새 호스트에 기존 DB를 연결할 때는 하한을 먼저 복원해야 한다. 관리형 DB 배포는 AZURE.md의 DEPLOY_DIR 하한 규칙을 따른다.

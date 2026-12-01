# 020 — 로컬 Docker와 CD 준비

기록일: 2026-11-18. 승인 범위는 로컬 검증과 배포 준비이며 원격 배포 대상은 미정이다.

## 구현 이유와 범위

기존 Dockerfile은 backend 디렉터리만 복사해 외부 demo/receiver 소스와 runtime 배포물을 포함하지 못했다.
루트 build context의 다단계 Dockerfile에서 bootJar와 receiverDistribution을 빌드하고 app/receiver target을 나눴다.
실행 이미지는 Java21 JRE와 UID/GID10001을 사용한다. 빌드 context에서 .env/.local/Git/로컬 산출물을 제외한다.
Compose의 기존 db 프로필·PostgreSQL 포트·postgres-data 이름을 유지하고 app 프로필에 demo 수신기를 추가했다.
앱/수신기의 공유 named volume에 키를 owner-only 권한으로 생성한다. 외부 HTTP는 receiver 내부 서비스 이름으로만 허용하는 demo 프로필을 쓴다.

`scripts/container-smoke.py`는 별도 무작위 Compose 프로젝트/볼륨/포트를 만들며 `.env`를 읽지 않는다.
합성 관리자/DB 비밀번호를 출력하지 않고 환경으로 제공한다. 검증 후 자신의 자원만 삭제한다.

수동 image-publish 워크플로는 기본 빌드만 수행한다. publish=true와 demo environment 설정이 모두 갖춰진 경우에만 이미지 게시 단계를 제공한다.
`scripts/deploy-demo.sh`와 `infra/compose.images.yaml`은 명시한 프로젝트/두 immutable digest를 받고 pull→갱신→readiness→이전 로컬 이미지 rollback을 준비한다. 비밀은 환경으로만 받고 DB/서명 볼륨을 삭제하지 않는다.
워크플로/배포 스크립트 준비는 원격 실행·게시·실서비스 CD 완료와 구분한다. TLS/서버/도메인/비용/DB 운영은 아직 결정하지 않았다.

## 실제 검증

- Compose app 프로필 설정 렌더링 검사 성공. 합성 환경변수와 `--env-file /dev/null`을 사용했다.
- 격리 runner의 Python 구문 검사 및 수동 워크플로 YAML 파싱 성공.
- 초기 스냅샷의 다단계 앱 이미지 빌드에서 bootJar/receiverDistribution 성공. 최종 기능 통합 이미지는 별도 재검증 대상이다.
- 최종 기능 이미지의 첫 Compose 실행에서 api_keys.key_hash의 Flyway CHAR와 JPA VARCHAR 불일치로 앱 시작이 실패했다. Hibernate validate를 유지해 문제를 발견했으며 검증 조건을 낮추지 않았다. 해당 격리 프로젝트/볼륨은 정리했다. 미공개 V6의 key_hash를 VARCHAR(64)로 맞춘 뒤 재검증했다.
- 최종 app/receiver 이미지 빌드와 격리 Compose smoke 성공. app/receiver UID10001, 공유 키600:10001, host app/DB loopback 바인딩을 실제 검사했다.
- 세션+CSRF 로그인 → 프로젝트/대상/API 키 생성 → API 키 이벤트 접수202 → 자동 worker SUCCEEDED → 수신기 business_effects1개를 실제 확인했다.
- 같은 격리 fixture의 합성25건에서 접수202 25건, SUCCEEDED25건, SUCCESS 카운터 증가25를 확인했다. 지연 값과 작은 표본의 한계는 [부하 기록](../experiments/load-observed.json)에 있다.
- 자신의 DB/서명 볼륨을 삭제한 새 첫 실행에서 관리자 비밀번호 환경을 비우고 readiness UP, admin 활성화, 비밀번호 파일600:10001을 확인했다. 파일 내용은 읽지 않았다.
- 최종 smoke 프로젝트 flowhook-smoke-34fca5e5와 전용 볼륨을 정리했다. 사용자 DB/기존 컨테이너를 수정하지 않았다. smoke 전용 이미지 태그도 제거했으며 재사용 가능한 lab 이미지/빌드 캐시는 남겼다.
- 배포 스크립트 shell 구문/인자 누락/변경 가능한 이미지 태그 거절 검증 성공. 실제 registry pull/배포/이 스크립트의 rollback은 실행하지 않았다.

## 학습 내용과 다음 작업

이미지의 build context와 runtime classpath, JDK/JRE 분리, 비root 사용자, named volume의 초기 소유권, 컨테이너 서비스 DNS를 다룬다.
작은 실습: app의 준비 상태와 수신 DB 업무 효과 한 건을 확인하고, host에 receiver9090 포트가 열리지 않는 이유를 설명해 본다.
다음은 실제 배포 대상과 운영 제약을 결정한 뒤 최소 권한 registry 인증·승인 환경·배포/rollback을 연결하는 것이다.
Kubernetes는 별도 [학습 실험 기록](../experiments/kubernetes.md)에서 다룬다. 독립 kind에서 app2개/probe의 DB 장애 차이/Pod 삭제 복구/실패 rollout과 undo를 실제 검증하고 클러스터를 정리했다.

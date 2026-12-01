# 031 — Azure용 amd64 앱 이미지 ECR 업로드

2026-11-28. 사용자가 앱 이미지 빌드와 ECR 업로드를 요청했다.

## 선택·변경

기존 backend/Dockerfile의 app target과 현재 작업 트리 소스를 그대로 사용했다. Azure VM x64에 맞춰 linux/amd64로 크로스 빌드했다. Git 미커밋 변경이 포함되므로 커밋 기반 릴리스라고 부르지 않는다. 태그는 20261128-01이다. 별도 registry나 배포 자동화는 추가하지 않았다. .dockerignore에 **/*.pem과 **/*.key를 추가해 SSH 키가 빌드 컨텍스트에 들어가지 않도록 했다. Dockerfile은 backend 소스/Gradle/demo만 명시적으로 복사한다. 개인 키 내용은 읽지 않았다.

## 실제 검증

- docker build --platform linux/amd64 --target app -f backend/Dockerfile -t flowhook-app:20261128-01 . 성공. Gradle bootJar/receiverDistribution 7개 작업 실행 성공.
- image inspect linux/amd64, USER 10001:10001.
- 컨테이너 java -version Java21 실행 성공. /app/flowhook.jar 존재와 /app/flowhook-dev-key.pem 부재, UID10001 확인.
- ECR push 성공 후 AWS describe-images로 태그/digest/크기 재조회.
- digest: sha256:e3df92314b8e27407d48a886bfd52447256094d2e8950fd453ae6fd0dccd4117
- 원격 imageSizeInBytes: 160739784 (약161MB). 저장 요금/무료 제공량은 별도이며 실제 청구 비용을 측정한 수치가 아니다.
- ECR 로그인은 일회용 임시 Docker 설정에 저장하고 삭제했다. 기존 Docker 인증 설정을 변경하지 않았다. 토큰 출력/프로젝트 복사 없음.
- git diff --check 성공.

## 제한·학습·다음

앱 Java 시작 도구와 이미지 구조를 확인했으며 DB 연결/앱 readiness/165개 제품 테스트는 이번 작업에서 재실행하지 않았다. receiver 이미지는 별도로 업로드하지 않았다. Azure 앱 배포·Git 커밋/푸시 없음. immutable 태그와 digest의 차이, Apple Silicon과 x64 플랫폼 차이를 다뤘다. 다음은 Azure 실행에 필요한 receiver 이미지와 Compose/인증 준비 범위를 정한 뒤 원격 배포한다.

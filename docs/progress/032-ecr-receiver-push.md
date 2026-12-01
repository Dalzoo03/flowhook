# 032 — 수신기 이미지 ECR 업로드

2026-11-28. 사용자가 수신기 업로드까지만 요청해 Azure 배포는 진행하지 않았다.

## 선택·변경 이유

앱과 같은 Dockerfile의 receiver target을 linux/amd64로 빌드했다. 별도 프라이빗 flowhook-receiver 저장소를 서울 리전에 IMMUTABLE/AES256으로 생성했다. 별도 이미지로 앱/수신기 버전을 명시할 수 있지만 두 이미지 참조를 관리해야 한다. 제품 코드는 변경하지 않았다.

## 실제 검증

저장소 미존재 확인 후 생성 성공. Docker 빌드 성공(Gradle 단계 캐시 재사용). 이미지 linux/amd64, USER10001:10001, Receiver.class 존재와 Java21 실행 확인. ECR push 성공 후 describe-images 원격 조회 확인.

태그: 20261128-01

digest: sha256:82f81fe2172f533cd95fe37f5774739a1121667ee135acd87c63ea619807f9f1

임시 Docker 인증 설정만 사용하고 삭제했으며 토큰을 출력하거나 프로젝트에 복사하지 않았다.

## 제한·학습·다음

수신기 실제 HTTP/DB 통합과 전체 제품 테스트는 이번에 실행하지 않았다. 빌드·이미지 구조·원격 업로드 검증까지만 완료. 저장/전송 비용은 별도이며 미측정이다. 이미지 보관과 실행의 구분을 다뤘다. 다음은 사용자 요청 시 Azure ECR pull 인증과 Compose 실행 준비. Azure 배포·계정 권한 변경·Git 커밋/푸시 없음.

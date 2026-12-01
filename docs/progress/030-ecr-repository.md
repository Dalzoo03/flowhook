# 030 — AWS ECR 저장소 생성

2026-11-28. 사용자가 명령어로 저장소 생성을 요청했다.

## 변경 이유·선택

AWS ECR 이미지 보관과 Azure VM 실행을 분리하는 배포 학습. 서울 리전 프라이빗 flowhook-app, IMMUTABLE 태그와 AES256을 선택했다. 같은 태그 덮어쓰기를 막는 대신 버전별 태그가 필요하다. AWS와 Azure 인증·비용을 각각 관리해야 한다. 계정 인증 설정은 변경하지 않았다.

## 실제 검증

AWS CLI STS 인증 확인 후 describe-repositories에서 RepositoryNotFoundException으로 미존재 확인. create-repository 성공 응답에서 IMMUTABLE/AES256 확인. describe-images 결과 이미지 0개. 인증 파일이나 키 원문을 읽거나 복사하지 않았다. 코드 변경이 없어 제품 테스트·성능 측정은 해당 없음.

## 제한·학습·다음

저장소 생성만 완료. 이미지 빌드/push·원격 앱 배포·AWS 무료 제공량 확인은 미수행. Azure VM과 Docker는 사용자 화면/보고에 의한 상태이며 원격 검증은 별도다. 무료 저장소라는 의미가 아니며 저장·전송 사용량에 따른 AWS 비용이 가능하다. 학습: registry와 실행 서버의 역할, immutable 태그. 다음은 기존 Docker 빌드 구성 확인 후 버전 태그 이미지 업로드. 커밋·푸시 없음.

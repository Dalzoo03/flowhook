# 038 — Azure CI/CD 및 원격 롤백

2026-11-29. 사용자가 CI/CD → Grafana → 앱2대/LB/장애 실험까지 자율 진행을 요청했다. 먼저 실제 CI/CD를 준비한다.

## 기준·선택·책임

변경 전은 수동 ECR 업로드/SSH 배포였다. GitHub main의 verify job이 통과한 뒤 ECR commit SHA 태그를 게시하고 digest로 배포한다. PR에는 테스트만 실행하고 클라우드 인증/배포 권한을 주지 않는다. GitHub demo 환경은 main branch만 허용한다. AWS OIDC는 두 ECR 저장소 게시 권한, Azure OIDC는 기존 앱 VM read/start/managed runCommand만 허용하는 custom role을 VM scope에 부여했다. 장기 AWS키/SSH개인키를 GitHub에 업로드하지 않았다.

Azure managed Run Command의 protectedParameters는 Linux 환경변수로 전달된다. 더미값 probe에서 positional 전달 실패를 확인하고 환경변수 방식 성공을 확인한 후 실제 ECR 단기 토큰을 전달했다. 토큰은 script/일반parameters에 포함하지 않고 private 임시 요청파일을 프로젝트 밖에 만들고 삭제했다.

scripts/deploy-azure.sh는 배포 동시실행 lock, digest 검사, pull-before-up, root readiness JSON/실제 컨테이너·포트 검사, 정상일 때만 active manifest/images 교체, 실패 시 이전 cached images/manifest 복구를 구현한다. 롤백 실패는 exit2로 구분한다. DB/비밀파일/서명볼륨은 배포 파일 교체 대상이 아니다. 스키마 migration 이후 구버전 호환성은 별도 책임이다.

## 현재 실제 검증

- 배포 제어 검사8개: 최초 실행7개실패(스크립트없음), 구현후8개통과. payload검사2개통과. 실제클라우드와 구분한다.
- actionlint 및 shellcheck 검사. unused loop warning을 수정했다.
- 기존 이미지로 Azure managed command 실제 재배포·readiness 성공. 보호된 단기 ECR 토큰으로 VM pull 후 임시 인증 삭제.
- Gradle test/assemble는 UP-TO-DATE로 기존 결과 재사용, receiverCheck는 실제 실행 성공. 새165개실행이라고 보고하지 않는다.
- Git 커밋/푸시는 AGENTS 지침 때문에 사용자 확인 요청을 보냈으며 답변 전에는 수행하지 않는다. 원격 GitHub Actions 실행은 아직 미검증이다.

원격 실패 이미지/복구의 결과는 후속 기록으로 구분한다. 다음 단계는 사용자 승인 후 GitHub 실제 실행, 이후 Grafana 관측이다.

## 원격 실패 이미지 검증

기존 앱에서 ENTRYPOINT /bin/false인 격리 후보 이미지를 만들어 ECR 임시 태그로 게시했다. Azure protected managed command로 배포한 뒤 실패/이전 cached 이미지·manifest 복구 문구, 원래 app digest, readinessUP를 실제 확인했다. 관리 명령 전체152.044초이며 순수 서비스 중단/복구SLA 측정이 아니다. 실패 이미지는migration전에종료하므로 migration후rollback 호환성은 미검증이다. 임시 ECR태그/로컬태그 정리. [실측](../experiments/azure-rollback-observed.json).

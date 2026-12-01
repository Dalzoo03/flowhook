# 브랜치·개발 환경 운영

2026-12-01 적용. 현재 로컬/원격의 장기 브랜치는 main과 dev다. 기본 브랜치는 main 유지, 평소 통합 작업은 dev에서 진행한다.

| 브랜치 | 역할 | Azure 배포 |
|---|---|---|
| main | 검증된 버전 보관 | 자동·수동 Azure deploy job 미실행 |
| dev | 개발 통합·실습 환경 검증 | 관련 파일 push 후 CI 성공 시 자동 배포, workflow_dispatch로도 가능 |

현재 Azure 환경은 하나이며 dev 전용으로 사용한다. main용 별도 운영 환경은 없다. 앱2대/관리형DB/공유데모환경은 기존 자원을 사용한다. main으로 합치는 행위는 이 설정에서 Azure 배포를 일으키지 않는다.

GitHub Actions azure-deploy.yml은 push dev, deploy 조건 refs/heads/dev다. PR은 검증만 수행한다. GitHub environment demo의 허용 branch는 dev 하나다. AWS/Azure OIDC는 environment:demo subject를 사용하므로 브랜치 전환을 위해 subject/장기키를 바꾸지 않는다. 배포 경로 필터에 없는 문서 수정은 자동 배포하지 않는다. 필요할 때 dev ref로 수동 실행한다.

## 향후 두 도구 협업

아직 Codex/Antigravity 작업 브랜치나 worktree는 만들지 않았다. 이후 dev에서 codex/작업명 또는 antigravity/작업명 브랜치와 별도 worktree를 만들어 수정하고, 검토 후 dev에 합친다. 검증한 버전을 main에 반영한다. 같은 파일을 두 도구가 동시에 수정하지 않는다. 작업 도구가 branch/worktree를 자동 생성하는지는 해당 도구 설정에서 확인한다.

현재 폴더 /Users/dalzoo/Desktop/flowhook은 dev를 체크아웃한다. 한 폴더에서 브랜치를 바꾸면 그 폴더를 여는 다른 도구에도 영향이 있으므로 동시 작업 전 worktree를 분리한다. 커밋·푸시·배포는 AGENTS.md의 사용자 승인 범위를 따른다.

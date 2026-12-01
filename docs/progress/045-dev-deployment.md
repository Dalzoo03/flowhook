# 045 — main/dev 분리와 dev 배포

2026-12-01 사용자 명시 요청: 브랜치는 main/dev만, 기존 미커밋 작업은 dev에 반영, Azure 배포 기준을 dev로 변경한다.

## 변경 전·선택

로컬/원격 main만 존재, SHA d641d66. Azure workflow push/배포조건과GitHub environment demo허용브랜치가main이었다. main에이전workflow를남기면main배포가계속될수있어,workflow의dev전용조건2곳만main의b4a352d로먼저커밋·푸시했다. 그기준에서dev생성,기존문서/정리/인수표변경은dev에반영한다. main기존제품이력유지/강제push/브랜치삭제없음. 새작업브랜치는아직생성안함.

## 변경·책임

워크플로push dev/refs/heads/dev조건, GitHub demo의branch허용은dev하나. OIDC는environment subject이므로AWS/Azure신뢰subject변경불필요. 기존Azure한환경을개발용으로사용하며main별도운영환경추가안함. 배포는두VM순차재시작일수있고DBmigration후rollback호환성은기존한계그대로다.

GitHub정책갱신첫요청은허용되지않는type키로HTTP422거부되었다. type없이name=dev만보내수정성공/응답확인. 원본에인증토큰미포함. actionlint/diff공백검사성공. 실제dev배포결과는후속기록으로남긴다.

브랜치운영은 ../BRANCH_WORKFLOW.md. 다음은dev실제배포후원격상태와이미지일치확인. 작은과제:dev의문서만수정할때배포되지않는이유와workflow_dispatch의ref가dev여야하는이유설명.

## 실제 dev 배포 성공

dev의a3886d0eb5f3d0700103993b9465a0d7cefb9029에서[Actions46611970325](https://github.com/Dalzoo03/flowhook/actions/runs/46611970325) workflow_dispatch실행성공. 이번dev커밋은문서변경이어서push경로필터대상아니므로dev ref수동실행으로검증했다. 이후관련앱/배포파일push는자동실행조건이다. verify175초/deploy191초(각job시간,SLA아님),새runner의검사성공. main/dev두브랜치의workflow가모두dev전용임과원격heads정확히2개/demo branch정책dev하나확인. main수동실행으로추가부하를주지않고guard구문과환경정책으로차단을확인했다.

Mac직접SSH는10초연결시간초과로실패했다. 원인확정없이NSG범위를확대하지않고AzureRunCommand를통해배포후runtime을별도확인한다. 실제이미지와readiness결과는dev-deployment-observed.json에보존한다. 배포job성공과직접SSH접속성공은다른조건이다. OIDC/AWS/Azure자격설정변경없음.

최종AzureRunCommand읽기확인:두VM의app/receiver이미지가dev SHA태그의ECR digest와모두일치하고readinessUP. app1a6aca045e250f7fb0aae05cbef3132341629e1a5541b87b604651278051ca25/receiver9ee07fe2fe8012fa2ff0d5660565c9dcd2dd07bbd3754a5d326912228bf3806c. 원본은[실행결과](../experiments/dev-deployment-observed.json), [브랜치조건](../experiments/dev-branch-configuration.json). 기존이미지참조는azure-images-before-dev-switch.json에보존하고azure-current-images.json갱신. 이벤트부하·Grafana전체검사는이번브랜치변경에서재실행하지않음. 최종문서/증거는dev에만커밋·푸시하며경로필터상재배포하지않는다.

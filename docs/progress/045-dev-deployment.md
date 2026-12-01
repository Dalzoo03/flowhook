# 045 — main/dev 분리와 dev 배포

2026-12-01 사용자 명시 요청: 브랜치는 main/dev만, 기존 미커밋 작업은 dev에 반영, Azure 배포 기준을 dev로 변경한다.

## 변경 전·선택

로컬/원격 main만 존재, SHA d641d66. Azure workflow push/배포조건과GitHub environment demo허용브랜치가main이었다. main에이전workflow를남기면main배포가계속될수있어,workflow의dev전용조건2곳만main의b4a352d로먼저커밋·푸시했다. 그기준에서dev생성,기존문서/정리/인수표변경은dev에반영한다. main기존제품이력유지/강제push/브랜치삭제없음. 새작업브랜치는아직생성안함.

## 변경·책임

워크플로push dev/refs/heads/dev조건, GitHub demo의branch허용은dev하나. OIDC는environment subject이므로AWS/Azure신뢰subject변경불필요. 기존Azure한환경을개발용으로사용하며main별도운영환경추가안함. 배포는두VM순차재시작일수있고DBmigration후rollback호환성은기존한계그대로다.

GitHub정책갱신첫요청은허용되지않는type키로HTTP422거부되었다. type없이name=dev만보내수정성공/응답확인. 원본에인증토큰미포함. actionlint/diff공백검사성공. 실제dev배포결과는후속기록으로남긴다.

브랜치운영은 ../BRANCH_WORKFLOW.md. 다음은dev실제배포후원격상태와이미지일치확인. 작은과제:dev의문서만수정할때배포되지않는이유와workflow_dispatch의ref가dev여야하는이유설명.

# 042 — GitHub 자동 배포 실제 실행

2026-12-01 사용자가 준비한 변경의 커밋·푸시와 실제 GitHub 자동 배포 실행을 명시적으로 승인했다. 이전038의승인대기는당시상태로보존한다.

## 실행 전

앱/인증/관리화면과배포실험이이전미커밋상태에함께있어검증한작업트리를한번에반영한다. 비밀파일은제외하며stage156파일의private-key/AWS키/GitHub토큰형식검사0건확인(전체비밀부재보장은아님). 이번로컬Gradle test/assemble는UP-TO-DATE이며새167개실행으로주장하지않는다. receiverCheck실제성공, Python22검사12.384초성공, actionlint/shellcheck/diff공백검사성공. 원격verify job은새runner에서실제제품테스트를실행한다.

## 성공 조건·책임

GitHub verify 성공→OIDC 인증→commit SHA이미지ECR게시→digest로두VM순차배포→각readiness확인. 이후LB/Grafana/Prometheus와배포digest를확인한다. 실패시원본job상태와원인을보존하고수정후재실행한다. DBmigration후이전이미지호환성·운영HA는이번검증에포함하지않는다. 짧은컨테이너재시작은발생할수있다.

현재원격실행전. 완료여부·run URL·commit·소요시간·실패/재시도·최종digest는실행후아래에추가한다. 사용자과제:verify실패와deploy실패시어떤자원까지변경되었는지Actions화면에서구분해보기.

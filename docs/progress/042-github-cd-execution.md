# 042 — GitHub 자동 배포 실제 실행

2026-12-01 사용자가 준비한 변경의 커밋·푸시와 실제 GitHub 자동 배포 실행을 명시적으로 승인했다. 이전038의승인대기는당시상태로보존한다.

## 실행 전

앱/인증/관리화면과배포실험이이전미커밋상태에함께있어검증한작업트리를한번에반영한다. 비밀파일은제외하며stage156파일의private-key/AWS키/GitHub토큰형식검사0건확인(전체비밀부재보장은아님). 이번로컬Gradle test/assemble는UP-TO-DATE이며새167개실행으로주장하지않는다. receiverCheck실제성공, Python22검사12.384초성공, actionlint/shellcheck/diff공백검사성공. 원격verify job은새runner에서실제제품테스트를실행한다.

## 성공 조건·책임

GitHub verify 성공→OIDC 인증→commit SHA이미지ECR게시→digest로두VM순차배포→각readiness확인. 이후LB/Grafana/Prometheus와배포digest를확인한다. 실패시원본job상태와원인을보존하고수정후재실행한다. DBmigration후이전이미지호환성·운영HA는이번검증에포함하지않는다. 짧은컨테이너재시작은발생할수있다.

현재원격실행전. 완료여부·run URL·commit·소요시간·실패/재시도·최종digest는실행후아래에추가한다. 사용자과제:verify실패와deploy실패시어떤자원까지변경되었는지Actions화면에서구분해보기.

## 실제 실행 최종 결과

커밋5507f3ce1cd325fda9950c91e2589577a0f03940을main에푸시했다. 최초push는원격문서수정2건때문에거부되었으며fetch/rebase로보존한뒤정상push했다. 강제push없음.

첫Actions실행은verify성공후AWS OIDC AccessDenied로deploy실패했다. GitHub의OIDC메타데이터와CloudTrail의실제principal에서immutable subject `repo:Dalzoo03@102957371/flowhook@1452222580:environment:demo`를확인했다. 미리구성한이름기반subject와달랐다. 기존AWS trust와Azure federation을그정확한subject로수정했다. wildcard/권한확대/장기키우회없이같은run의실패job만재실행했다. 다른저장소로인증범위를넓히지않았다.

[실제run attempt2](https://github.com/Dalzoo03/flowhook/actions/runs/46572124989/attempts/2) 성공. 새runner의verify job184초성공, 재실행deploy job186초성공. verify는첫attempt의성공결과를재사용했으며재실행때제품테스트를다시실행했다고주장하지않는다. 별도Backend CI와Deployment script checks도성공. GitHubjob시간은전체파이프라인/SLA/중단시간과다르다.

ECR SHA태그의digest와각VM의실행이미지일치확인:
- app sha256:f0c2c9221dd54bdaf01f88483121187aed94b095a21ce0f922b615a25d353bdb
- receiver sha256:66badfc7f9a295840ee587168de09c5378b5dbcc7dedf56b962257448a646e80

배포후실제20건:20220/SUCCEEDED20/SUCCESScounter+20. 접수p95340.018ms,완료관측p953465.258ms,전체9.631초. 200ms지연수신기/순차접수/동시0.5초polling/두앱지표합산조건의작은smoke이며이전100건성능비교와직접비교하지않는다. 대상비활성화/키폐기성공. 최초로컬점검은닫힌SSH터널로접수전실패하여터널을재개한뒤성공했다(앱오류아님).

Grafana12패널/API와Prometheus4target up확인. VM이미지는ECR commit태그digest와비교했다. 최신이미지참조는azure-current-images.json을갱신하고기존참조는azure-images-before-github-cd.json에보존했다.

## 보존한 근거

../experiments/github-cd-attempt-1.json, github-cd-attempt-2.json, github-oidc-subject-fix.json, github-workflow-results.json, github-cd-smoke.json, github-cd-final-health.json, github-cd-local-tunnel-failure.json. 실패결과는성공으로덮어쓰지않았다. 토큰/개인세션은미포함.

원인·변경·검증을마쳤다. 작은과제:GitHub환경이름demo를바꿨을때AWS/Azure의어느조건이함께바뀌어야하는지설명하기. 다음은실제사용자가커밋한작은변경으로자동배포경로를직접따라보기. ingress/DB HA·공개TLS·migration후rollback호환성은여전히미검증이다.

사용자재개시점이후로컬에파일명 2형태미추적중복파일이관측되었다. 원인미확정이며원본과비교결과를local-duplicate-files-observed.json에기록했다. 이번결과커밋에포함하거나임의삭제하지않는다. Java/마이그레이션중복은향후로컬빌드에영향을줄수있어다음개발전정리가필요하다. 이미성공한원격커밋에는포함되지않았다.

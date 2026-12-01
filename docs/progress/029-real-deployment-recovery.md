# 029 — 실제 로컬 이미지 교체·rollback 검증

2026-11-24. 미완료 디버깅 확인 요청에서 기존 본체의 확정된 미해결 오류는 기록상 찾지 못했다. 알려진 미측정 전체를 재실험하는 대신026의 실제registry/Compose복구 검증 공백을 작은 다음 단계로 선택했다.

## 판단·트레이드오프·책임

대체명령테스트는 빠르고 분기를 고정할 수 있지만 실제이미지참조·pull·Compose재생성·볼륨보존은 증명하지 못한다. 원격배포 대신 loopback전용 일회용registry와무작위Compose프로젝트/합성비밀번호/별도포트를 사용했다. 사용자DB/.env/인증파일은읽지않았고기존컨테이너·클러스터설정을바꾸지않았다. 로컬registry push는외부저장소게시가아니다.

scripts/deploy-smoke.py를추가했다. 정상앱은기존Java21앱이미지의runtime에현재패키징JAR를복사하며수신기는기존실험이미지를쓴다. 깨진후보는같은앱에/bin/false진입점을지정한다. 무작위registry경로에push한immutable digest두개로실제deploy-demo.sh를호출한다. 비용은이미지빌드/저장·임시컨테이너준비시간이다. 원격인증·TLS·네트워크장애·DB다운마이그레이션은범위밖이다.

## 실제 재현과 결과

`python3 scripts/deploy-smoke.py --allow-isolated-deployment` 성공. 대체Docker명령없이실제Docker/registry/Compose/HTTP/psql/stat으로검증했다.

- 정상digest이미지첫배포→readinessUP:11.396초.
- 즉시종료되는새이미지로실제교체→배포실패exit1→이전정상digest복구/새앱컨테이너ID/readinessUP:7.857초.
- DB에미리넣은합성marker42유지.
- 서명named volume이름유지및키파일권한600확인. 키내용은읽지않았다.
- 자신의Compose컨테이너/DB·서명볼륨/registry컨테이너/임시이미지참조정리확인.
- [원본보고서](../experiments/deployment-observed.json)에PASS·사용JAR해시·기본이미지ID·실제관측시간·정리결과보존.

새로운제품버그는이번실험에서재현되지않았다. 기존026수정후의복구동작을실제통합환경에서확인한성과다. shell구문/Python구문/git diff --check검사도성공했다. Java코드변경이없어165개JUnit은재실행하지않았다.

## 제한·학습·다음

1회로컬관측으로운영복구SLA·무중단·데이터무손실을보장하지않는다. 이번실패이미지는migration전에즉시종료한다. 새버전migration적용후이전코드호환성과receiver업무처리까지복구하는경우는별도검증이필요하다. 기존키내용해시를비교한것이아니므로볼륨보존/파일존재·권한검증으로한정한다.

작은과제:스크립트의실패종료1이왜복구실패를뜻하지않는지,DBmarker와readiness를함께검사하는이유를설명한다. 다음은공개배포대상/예산결정전로컬검증단계가정리된상태다. 후속제품개발은허용외부송신정책과endpoint별키운영중작은범위를선택한다. 공개배포·커밋·푸시없음.

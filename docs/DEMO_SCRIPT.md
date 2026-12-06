# FlowHook 3~5분 시연 대본

근거 수치는 [포트폴리오 보고서](PORTFOLIO_REPORT.md)와 원본 링크의 값만 말한다. 실제 리허설 기록은 아직 없다.

**사전 준비(녹화 전):** 로컬 격리 Compose 또는 SSH 터널 데모 환경을 띄워 둔다. 관리자 비밀번호·API 키·서명키 원문·서버 IP·`.env`가 화면이나 터미널 기록에 남지 않게 한다(비밀번호 입력란 가림, 셸 history 확인). 수신기 URL은 `http://receiver:9090/webhooks`를 쓴다.

## 0:00–0:45 문제와 아키텍처

- 화면: [보고서 2장 표](PORTFOLIO_REPORT.md#2-핵심-설계-결정).
- 말할 것: "웹훅은 수신자가 느리거나 죽어도 상태를 잃으면 안 됩니다. FlowHook은 접수와 전달을 분리하고, 선점 커밋 → 트랜잭션 밖 HTTP → 결과 저장으로 나눴습니다. 처리 중 죽으면 lease가 만료돼 `UNKNOWN`으로 회수되고 다시 보냅니다. 그래서 두 번 갈 수 있고, 수신기가 delivery ID로 중복을 막습니다."

## 0:45–2:00 콘솔 로그인 · endpoint 등록 · 서명키 1회 노출 · 활성화

1. 콘솔 로그인(세션 + CSRF). 비밀번호 입력은 화면 가림.
2. 프로젝트에서 endpoint 등록(eventType 예: `demo.created`).
3. 서명키 모달: "원문은 지금 한 번만 보입니다. 서버는 AES-GCM 암호문만 저장하고 목록·로그에 원문을 남기지 않습니다." **원문 부분은 블러 처리하거나 합성 환경 키만 보여준다.**
4. 수신기 등록 후 endpoint 활성화. (서명키 발급이 꺼진 설정이면 legacy 키 경로임을 짧게 언급.)
5. API 키 발급: 마찬가지로 한 번만 노출, DB에는 해시만 저장된다고 설명. 원문 가림.

## 2:00–3:30 이벤트 접수 · 전달 · 실패/재시도 · 수동 재처리 · 멱등성

1. 터미널에서 `/v1/events`로 이벤트 접수(`Authorization: Bearer` 값은 환경변수로 넣고 출력하지 않는다) → 202.
2. 콘솔 전달 목록에서 `PENDING → SUCCEEDED`, 상세의 시도 이력(HTTP 상태·소요 시간) 확인.
3. 실패 흐름: 실패하는 수신 경로로 보낸 전달이 `RETRY_WAIT`·backoff를 거쳐 재시도 예산을 쓰면 `DEAD`가 되는 것을 상세 이력으로 보여준다.
4. `DEAD` 전달을 사유와 함께 수동 재처리 → 새 round로 `PENDING` 복귀. "처리 중(PROCESSING) 작업은 재처리가 409로 거절됩니다."
5. 같은 delivery가 다시 와도 수신기 `business_effects`는 1건임을 설명(아래 SC-004 수치로 연결).

## 3:30–4:30 SC-004 강제 종료·복구 증거와 한계

- 화면: [summary.json](experiments/sc004-crash-100/summary.json) (필요하면 `python3 scripts/crash-recovery-100.py` 실행 녹화본, 약 60초).
- 말할 것: "100개 이벤트 처리 중 app 컨테이너를 `SIGKILL`했습니다. 직후 PENDING 96, PROCESSING 1, SUCCEEDED 3. 재기동 후 35.8초 만에 100개 모두 성공했고, 처리 중이던 1건은 `UNKNOWN`으로 회수돼 다시 보내져 수신 101회였지만 업무 효과는 정확히 100건이었습니다."
- 한계(반드시 말함): exactly-once는 아니고 수신기 멱등성에 의존한다, 이 실험은 1회 실행이다, Nginx 단일장애점·DB HA 꺼짐, 공개 HTTPS/도메인 미완료, 서명키 기능은 실제 두 VM 운영 전환 전이다.

## 4:30– 마무리(선택, 30초 이내)

- 검증 요약: 전체 JUnit 206개 중 205개 성공(1개는 로컬 Testcontainers 연결 오류, 표적 재실행 4/4 성공), Node 10/10, Python 22/22. Azure 두 VM 배포 근거는 [045](progress/045-dev-deployment.md).

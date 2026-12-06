# 050 — A3a 수신기의 key ID별 검증

2026-12-05. 사용자가 남은 작업을 자율적으로 찾아 계속 진행하도록 요청했다. 커밋/푸시/배포/인증 설정 변경 금지는 유지한다. STATUS/049와 receiver·배포 코드를 읽고 A3를 수신기(A3a)와 배포 호환 준비(A3b)로 분리했다.

기준: 기존 receiver가 key ID 헤더를 무시하고 공통키 서명을 허용했다. [RED](../experiments/a3-receiver/red.txt)에서 unknown ID+legacy 서명의 거절 검사가 실패했다. ReceiverKeys의 시작 시 불변 매핑으로 선택 키 한 개만 검증하며 absent 헤더만 legacy로 처리하도록 수정했다. 요청마다 파일을 읽는 대안보다 부하/오류 경계를 줄이지만 키 추가 후 재시작이 필요하다(이론 비교, 성능 미측정).

UUID.key 전용 디렉터리 loader와 env RECEIVER_SIGNING_KEY_DIRECTORY를 추가했다. Base64 32바이트·owner-only 권한·일반 파일·canonical UUID를 요구하고 symlink를 거절한다. 기존 start overload와 legacy 동작을 유지했다. 수신기에 앱 보호키를 공급하지 않는다. README에 등록·재시작·두 수신기 준비·키 유지 책임을 명시했다.

검증: receiverCheck의 미등록/오류/중복 key ID·잘못된 서명·legacy·파일 거절과 실제 sender worker→receiver/receiver 재시작 후 동일 delivery 업무 반영 보존 검사 성공. JUnit 통합 테스트 2개(실패/오류/건너뜀0) 새 실행, receiverCheck 실제 실행 성공. assemble은 UP-TO-DATE로 새 빌드라고 주장하지 않는다. [원본·조건](../experiments/a3-receiver/summary.json)·[XML](../experiments/a3-receiver/xml/)·[출력](../experiments/a3-receiver/integration.txt). 중간 테스트 IOException import 누락 컴파일 실패도 원본에 남겼다. 독립 리뷰에서 추가 구체적 결함 없음; 리뷰어는 실행하지 않았다. diff 공백 검사 성공.

학습: 키 선택과 서명 검증 분리, unknown ID fail-closed, 메모리 캐시의 재시작 계약, 수신기 DB 멱등성과 키 관리의 독립성. 작은 과제: 알 수 없는 ID에서 공통키를 시도하면 어떤 공격/오설정을 숨기게 되는지 설명하기. 다음은 A3b 앱/수신기 전용 마운트와 배포 rollback 하한 준비다. 실제 두 VM·새 키 운영 활성화·배포·커밋/푸시는 미실시다. legacy 키의 기존 유출 위험은 전환 완료까지 남는다.

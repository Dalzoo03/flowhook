# 047 — 호환 버전 A 범위와 A1 구현 계획

2026-12-03. 사용자의 다음 작업 요청에 따라 직전 예고한 호환 버전 A의 구현 범위를 정리했다. STATUS/046/설계와 EndpointService, EventRepository, DeliveryService/Transactions/Worker, receiver 및 migration/배포 참조를 확인했다.

[계획](../superpowers/plans/2026-12-03-signing-key-compatibility.md): A1 가산 스키마·AES-GCM → A2 고정 키 송신 → A3 receiver·배포 호환 준비로 분리했다. 다음 작은 구현은 A1만이다. 신규 endpoint inactive 결정은 B의 키 발급 경로에서 적용하고 A에서 기존 생성 계약을 먼저 바꾸지 않는다. 사용자 선택을 번복한 것이 아니라 단계별 적용 시점을 명확히 한 것이다.

대안인 전체 동시 구현은 리뷰·회귀 범위가 커 제외했다(이론 판단). 계획 선택/작성 완료이며 코드·테스트·DDL 실행·하네스·원격 상태·배포는 미실시다. 성능 비교는 문서 작업으로 해당 없음. 문서 링크 존재와 diff 공백 검사를 확인한다. A1은 상세 계획이고 A2/A3는 착수 시 계약을 더 구체화할 후속 범위다.

학습: 스키마 확장과 기능 활성화의 분리, NULL legacy 의미, 암호 기능 단위 검증과 두 서버 운영 검증의 차이. 다음은 A1 구현 및 해당 테스트 실제 실행. 커밋/푸시/배포하지 않는다.

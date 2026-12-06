# 052 — B1 신규 endpoint 키 최초 발급·비활성 생성

2026-12-05. 자율 진행 요청에 따라 STATUS/051·F-03·설계·A 계획을 확인하고 [B1 계획](../superpowers/plans/2026-12-05-endpoint-key-issuance.md)을 작성했다. 사용자 선택 ①(키 등록 후 활성화)을 신규 발급 경로에 적용한다. 기존 endpoint 키 이전/비상 교체는 다음 작은 작업으로 분리한다.

## 기준·선택

기존 생성은 active=true·공통키뿐이었다. [컴파일 RED](../experiments/b1-issuance/red-compile.txt)는 protector encrypt API 부재, [기능 RED](../experiments/b1-issuance/red-functional.txt)·[XML](../experiments/b1-issuance/red-xml/)는 최초 키/비활성/no-store/보호키 실패 rollback 부재를 확인했다.

전환 상태는 VM별 환경변수 대신 V11의 singleton DB 행(default disabled)으로 통일한다. 현재 운영 전환은 열지 않는다. enabled인 경우 등록된 보호키가 필요하고, 공유 잠금으로 전환 상태를 생성 트랜잭션에 고정한다. 상태 누락은 legacy로 대체하지 않는다. 기존 데이터 backfill·기존 endpoint 활성 상태 변경은 없다.

새 보호키 로더나 의존성 대신 DeliverySigningKeys.encrypt를 재사용한다. 생성 응답 전용 EndpointCreated만 raw key를 가지며 목록/수정 DTO에는 UUID만 둔다. nonce 충돌은 ON CONFLICT(protection_key_id,nonce) DO NOTHING 후 최대3회 재암호화하므로 PostgreSQL transaction abort 상태에서 계속 실행하지 않는다. 보호키 자동 생성/registry 자동 덮어쓰기/원문 재조회 API는 없다. DB 상태 전환·기존 VM 공급/수신기 등록은 운영자 책임이다.

## 구현

- V11: endpoint_signing_configuration 단일 행, enabled=false 기본, 보호키 registry FK/활성화 시 보호키 필수. 기존 fixture가 registry CASCADE TRUNCATE하는 경우 기본 disabled 행을 다시 넣도록 보완했다. migration 기대 개수·최종 버전만 갱신했다.
- EndpointService: 프로젝트 잠금/한도/소유권/입력 검증 유지, endpoint inactive 저장과 키 생성/암호화/키 참조 저장을 동일 트랜잭션에 둔다. 실패하면 endpoint와 키가 함께 rollback된다.
- EndpointCreated: 평평한 기존 생성 응답 필드와 최초 signingKey, 비밀 redacted toString, Cache-Control:no-store. Endpoint 목록/수정에는 signingKeyId만 제공한다.
- console: 최초 키/ID 모달·복사·등록 후 명시 활성화 안내. 기존 모달 닫기 DOM 제거를 활용하고 state/localStorage에 저장하지 않는다. 기본 legacy 모드에서는 기존 생성 동작을 유지한다.
- readiness는 현재 활성 보호키 및 전환 상태 누락까지 검사한다. 누락 상태의 readiness가 UP이던 문제를 [추가 RED](../experiments/b1-issuance/red-missing-state.txt)·[XML](../experiments/b1-issuance/red-missing-state.xml)로 확인해 fail-closed로 보완했다.

## 리뷰 중 비동기 UI 오류

독립 리뷰에서 발급 요청 중 창을 닫거나 로그아웃/프로젝트 전환 후 늦은 응답이 비밀 모달을 다시 여는 P2를 발견했다. 같은 패턴의 새 endpoint와 기존 API 키 발급 두 호출자를 확인했다. 실제 console 함수로 지연 Promise를 구동하는 Node 기본 test/vm 검사에서 10개 중8개 실패를 [RED](../experiments/b1-issuance/red-ui-race.txt)로 재현했다. 공통 modalScope로 창 버전·열림 상태·프로젝트·동일 user 객체를 캡처/확인하고, 원래 화면이 아니면 응답을 표시하지 않도록 수정했다. [GREEN](../experiments/b1-issuance/green-ui-race-final.txt) 10개 성공. 테스트는 실제 함수 소스를 사용하지만 DOM 전체 브라우저 검증은 아니므로 별도 UI 확인을 수행한다. CI verify에 이 Node 검사를 연결했다. 사용자가 요청 중 닫으면 생성은 완료될 수 있으나 키를 다시 띄우지 않는다. 해당 대상은 inactive로 남으며 분실 재발급은 후속 범위다.

## 실제 검증과 제한

전체 JUnit187개 새 실행(실패/오류/건너뜀0), receiverCheck 실제 loopback, assemble 성공. [원본 출력](../experiments/b1-issuance/full-suite.txt)·[XML](../experiments/b1-issuance/full-xml/)·[조건/집계](../experiments/b1-issuance/summary.json). 이후 JS 비동기 보완은 Node10개로 새 검증했고, [최종 UI artifact 빌드](../experiments/b1-issuance/ui-artifact-build.txt)를 별도로 실행했다. actionlint와 node --check/diff 공백 검사 성공. 테스트/브라우저는 합성 데이터만 사용하며 사용자 키/인증 파일은 읽거나 복사하지 않는다. 실제 UI 결과는 후속 기록에 추가한다.

이번 작업은 프로젝트 기능 코드·로컬 테스트 DB만 변경했다. 운영 DB 전환 상태·계정/인증 설정·원격 서버·커밋/푸시/배포는 변경하지 않았다. 전체 V1 인수/운영 이전 완료로 주장하지 않는다.

## 학습·다음

SecureRandom·AES-GCM 복구 가능 저장·최초 노출 DTO, 생성 원자성, DB 전환 공유 잠금, nonce 충돌과 PostgreSQL 오류 상태, 늦은 UI 응답의 비밀 노출 방어를 다뤘다. 작은 과제: 생성 응답 후 창을 닫으면 왜 GET으로 원문을 다시 조회할 수 없어야 하는지, 닫은 창에 늦은 응답을 표시하면 왜 안 되는지 설명하기. 다음은 기존 endpoint의 키 준비/명시 전환 및 키 분실/비상 재발급의 최소 경로를 구체화해 구현한다.

## 실제 브라우저와 추가 암호 경계 검사

별도 임시 디렉터리의 새 Java 앱·격리 Docker PostgreSQL·합성 계정/보호키로 UI를 실행했다. 사용자 기존 .env/개인 계정/키 파일은 사용하지 않았다. Aside 실제 브라우저에서 신규 inactive, 최초 ID/원문 표시, 닫은 후 DOM 제거, 수정 시 ID만 표시, 명시 활성화와 reload 유지, 지연된 생성 응답 전에 닫은 뒤 키 모달이 다시 열리지 않음을 확인했다. [비밀값을 제외한 브라우저 최종 원본](../experiments/b1-issuance/browser-result.txt)·[DB 후속 관측](../experiments/b1-issuance/browser-db-observed.txt). route interception이 없어 브라우저 fetch 응답 지연으로 같은 조건을 만들었다. 클립보드에 키를 복사하지 않았다. 길이 검사만 수행하고 원문/세션/CSRF는 보고서에 저장하지 않았다.

자체 점검에서 보호키 ID 별 nonce 제약은 같은 AES 키가 별칭 ID로 등록되면 부족함을 확인했다. [alias RED](../experiments/b1-issuance/red-protection-alias.txt)·[XML](../experiments/b1-issuance/red-protection-alias.xml)로 중복 등록 허용을 확인하고 V11에 fingerprint UNIQUE를 추가했다. 기존 중복 데이터가 있다면 migration이 실패하며 임의 병합/삭제하지 않는다. 이는 미배포 신규 V11 작업 안의 변경이며 V1~V10은 수정하지 않았다. 관련 전체 회귀 결과를 최종 기록에 남긴다.

재리뷰에서 modalScope 보완을 확인했고 추가 구체적 B1 결함은 없었다. 리뷰어는 테스트/브라우저를 직접 실행하지 않았다.

## 최종 결과

최종 `./scripts/backend.sh test receiverCheck assemble`: exit0, BUILD SUCCESSFUL, JUnit188개 새 실행(실패/오류/건너뜀0), receiverCheck 실제 loopback, assemble 성공. [최종 출력](../experiments/b1-issuance/final-suite.txt)·[최종 XML](../experiments/b1-issuance/final-xml/)·[누적 원본/조건/집계](../experiments/b1-issuance/summary.json). 이전187개 실행과 alias RED를 덮어쓰지 않았다. Node UI10개 성공·actionlint·node --check·diff 공백 검사도 성공했다. GitHub runner 실행 결과로 주장하지 않는다.

브라우저 실습 후 생성한 테스트 탭만 닫고 임시 앱/자체 DB 컨테이너/합성 보호키 디렉터리를 제거했다. docker ps --all의 해당 이름 필터와 임시 폴더 부재로 정리를 확인했다. 실제 사용자 세션/다른 탭/컨테이너는 건드리지 않았다. 보호키 alias 제약 보완도 독립 리뷰에서 문제 없음 확인. 현재 운영 전환은 계속 닫혀 있고 기존 endpoint의 키 준비/전환·재발급과 실제 두 VM 공급은 다음 범위다.

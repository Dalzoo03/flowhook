# 048 — A1 가산 스키마와 AES-GCM

2026-12-03(KST). 사용자 요청: “다시 A1부터 구현”. 범위는 047 계획 A1만이다. STATUS/047와 현재 코드·migration 테스트·scripts/backend.sh를 확인했다. A2 송신, A3 수신/배포, B 발급은 포함하지 않는다.

## 기준·선택·책임

변경 전에는 암호 모듈과 V9/키 참조 열이 없었다. 먼저 새 테스트를 작성해 cipher 미구현 컴파일 실패를 확인했고, cipher 구현 뒤 migration 테스트에서 ep.current_signing_key_id 열 없음 실패를 확인했다. 원본: [cipher RED](../experiments/a1-signing/red-cipher.txt), [migration RED](../experiments/a1-signing/red-migration.txt), [실패 XML](../experiments/a1-signing/red-migration.xml).

기존 문서가 미커밋 상태이고 현재 폴더가 dev이며 이 세션에 동시 코드 편집자는 없어 현재 작업 폴더에서 수행했다. 브랜치/worktree/계정 설정을 변경하지 않았다. 다른 도구와 동시 편집은 하지 않아야 한다. pi 전용 flowhook_verify는 이 도구 세션에서 호출할 수 없고 기존 pi task는 health 골격뿐이므로 기존 backend.sh로 직접 검증한다. 하네스 PASS로 보고하지 않는다.

표준 JCA AES/GCM/NoPadding을 사용하고 새 의존성은 없다. 수동 암호 구현·평문 저장은 제외했다(이론 비교). 보호키 파일 로딩/DB 저장 서비스/nonce 충돌 재시도는 A2 이후 책임이며 아직 호출 경로가 없다. 기대 효과는 DB 단독 유출 방어의 기반이지 제품 전체 키 분리 완료가 아니다. 성능 측정은 이번 정확성 작업에서 미실시다.

## 변경

- V9: endpoint_signing_keys와 nullable endpoint/delivery 키 참조, endpoint 소속 복합 FK, 보호키별 nonce 유일성, nonce/암호문 길이 검사. 기존 데이터 backfill/삭제 없음.
- SigningKeyCipher: 32바이트 보호키·원문, 12바이트 무작위 nonce, 128비트 tag, AAD 인증. 입력 검증, 배열 방어 복사, 비밀 비출력, 인증 실패 명시 처리.
- 새 테스트: roundtrip·nonce·배열 격리·key/AAD/nonce/ciphertext/tag 변조·길이 거절 및 V8 데이터 보존/타 endpoint 참조/중복 nonce/길이/참조 키 삭제 거절.
- 기존 migration 테스트의 실행 개수/최종 버전 기대값만 V9에 맞춰 갱신. 데이터 보존·인수 assertion을 약화하지 않았다.

## 검증

별도 코드 리뷰에서 A1 범위 수정 필요 사항 없음. 리뷰어는 테스트를 직접 실행하지 않았으며 운영 안전성 전체 보증이 아니다. 전체 JUnit 실행 결과는 아래 후속 기록에 남긴다. 실제 명령: `./scripts/backend.sh test`; Gradle test가 새로 실행되는 결과를 확인한다. Testcontainers 격리 PostgreSQL을 사용하고 원격/사용자 DB를 초기화하지 않는다.

## 학습·다음

AES-GCM의 암호화/인증 태그와 AAD, 복호화가 필요한 송신키와 해시 인증의 차이, 복합 FK로 키 소속을 강제하는 방법을 다뤘다. 작은 과제: SigningKeyCipherTest에서 AAD의 endpoint 부분을 바꿨을 때 어떤 예외가 발생하는지 설명해 보기. 다음은 A2 고정 키 참조 송신의 세부 계약 확인 및 구현이다. 커밋/푸시/배포는 하지 않는다.

## 최종 실제 검증

`./scripts/backend.sh test`: exit 0, BUILD SUCCESSFUL。JUnit **171 tests / 0 failures / 0 errors / 0 skipped**, test task 실제 실행. `./scripts/backend.sh receiverCheck`: exit 0, 실제 loopback 검사 성공. 소요 시간은 각각 Gradle 출력의 1m22s/4s이며 성능 지표가 아니다. 원본·실행 조건·suite별 시각·건수는 [summary.json](../experiments/a1-signing/summary.json), [전체 출력](../experiments/a1-signing/green-suite.txt), [JUnit XML](../experiments/a1-signing/green-xml/), [receiver 출력](../experiments/a1-signing/receiver-check.txt)에 보존했다. 초기 컴파일 실패와 migration 실패도 덮어쓰지 않았다. `git diff --check` 성공. A1 계획 체크 항목만 완료 표시했다.

원인/변경/검증 구분: 기존에 없던 키 저장 열/암호 모듈을 추가하는 기능 작업으로서 RED는 의도한 결손 재현이다. 배포 장애를 고쳤다고 주장하지 않는다. 기존 전달 동작의 자동 회귀 근거는 확보했지만 두 VM 실제 운영 이전·보호키 공급·키 발급·A2 송신은 검증하지 않았다. 원격 상태·Azure 비용·운영 성능은 미조회/미측정이다.

# 023 — 서비스 통합·실제 실행·최종 검증

2026-11-18. 사용자가 V1 완성 작업 전체와 Redis/Kafka/Kubernetes 실험을 승인했고, 배포 환경은 미정이므로 로컬 검증·CD 준비까지만 수행했다.

## 구현과 경계

인증·프로젝트·키(017), 검색·상세·재처리(018), 관리 화면(019), Docker/CD 준비(020), Redis/Kafka(021), 지표·작은 부하(022)를 통합했다. 실험 인프라는 본체 기본 실행과 분리했다. 사용자 DB에서 임의의 전달을 실행하거나 초기화하지 않았다. 모든 실제 실행 fixture는 합성 계정/별도DB·자원이었다.

기존 프로젝트1 데이터를 보존해 admin 소유로 편입하고 모든 프로젝트 worker를 지원한다. 관리자의 로그인 세션과 서버 접수용 API 키를 분리했다. 일반 CRUD는 JPA, 잠금·JSONB·선점은 필요한 SQL을 유지했다.

## 실제 검증과 수정 이유

- 전체162개 JUnit, 실패·오류·스킵0, receiverCheck 실제loopbackHTTP 검사와 assemble 성공. 기존147개에 인증5/조회재처리6/마이그레이션1/지표3을 추가했다.
- 최종 테스트는 같은 디렉터리의 결과 파일 충돌을 피하려고 순차 실행했다. 최초 병렬 Gradle은 결과파일 충돌로 실패했으며 성공으로 계산하지 않았다.
- 테스트 종료 뒤 캐시된 Spring 세션 정리 작업이 이미 종료된 Testcontainers DB에 접근하는 로그가 있었다. 각 SpringBootTest 뒤 컨텍스트를 닫는 DirtiesContext를 적용했고 전체 재실행에서 해당 예외가 사라졌다. 테스트의 검증조건은 완화하지 않았다.
- 미공개V6의 API 키해시 CHAR/VARCHAR 불일치를 Hibernate validate와 패키징 앱 시작이 발견했다. VARCHAR64로 통일하고 전체/Compose 성공을 확인했다. 기존 공개 마이그레이션은 변경하지 않았다.
- 접수 API를 Bearer로 보호한 뒤 Swagger에 보안 스키마가 빠져 키를 입력할 수 없었다. OpenAPI 스키마·operation 보안조건을 검사하는 테스트가 실패함을 확인한 뒤 eventApiKey Bearer 표시를 추가했다. 관리 변경은 CSRF를 처리하는 콘솔을 사용한다.
- 실제 브라우저 일회용 DB에서 DEAD(누적2/version4)→PENDING(회차2/회차시도0/누적2/version5), 이전500시도2건과 재처리사유 보존, 로그인/프로젝트생성/로그아웃 및 JSON원문표시를 확인했다. 이후 자신의 앱/DB를 정리했다.
- 실제 Docker app/receiver 빌드·비root/키권한·세션→키접수→서명전달→업무1건, 비밀번호파일 최초생성을 검증했다. 일회용25건 접수/최종성공/성공counter+25 관측은022에 수치와 한계를 기록했다.
- Redis/Kafka 실제실험·kind DB정지/복구·Pod교체·나쁜이미지rollout/undo 결과와 자원정리는 각 기록에 남겼다. Kafka는 controlled omission, kind는 단일노드다.

## 학습과 작은 과제

이번 흐름은 로그인권한→API키프로젝트→원자적접수→선점→HTTP→완료/예약→lease회수→명시적새회차로 연결된다. 기술 이름보다 각 경계가 어떤 실패를 막는지 설명하는 것이 목표다.

작은 과제: 실패수신기 전달을 DEAD까지 기다리고 상세의 누적횟수/회차/version을 적는다. 새회차재처리 후 어떤 값이 유지·증가·초기화되는지 설명한다. 다음에는 DB장애 때 readiness와liveness가 달라야 하는 이유를 kind기록에서 찾아본다.

## 미실행·제한·다음

개인 pi 로그인/모델/인증 설정·사용자 DB초기화·커밋/푸시·registry게시·원격배포는 수행하지 않았다. 새 사용자DB의 V6/V7적용은 앱재시작 때다. CD스크립트의 실제원격실행/rollback, 운영TLS/비밀관리/백업/HA, 전체모바일/접근성조합·대규모성능은 미검증이다.

다음은 사용자가 새 콘솔에서 로그인→기존대상확인→키발급→이벤트접수→상세/재처리를 직접 실행해보는 것이다. 이후 배포대상/예산을 정한 뒤 공개데모보호와 운영복구를 구체화한다. Redis/Kafka/Kubernetes를 본체에 한꺼번에 추가하지 않는다.

## 실행 중 health 확인 — 2026-11-18 15:51 KST

사용자가 localhost:8080/api/health 접속 실패를 문의했다. 같은 주소로 실제 HTTP 요청을 보내200과 {"status":"UP"}를 받았고 Java가127.0.0.1:8080에서 수신 중임을 확인했다. PostgreSQL 컨테이너도healthy였다. 앱·설정 변경이나 재시작은 하지 않았다. 현재 접속 실패는 재현되지 않아 과거 원인은 확정하지 않는다. 다음은 사용자 브라우저 새로고침과 지속 시 실제 오류 문구 확인이다. 학습: HTTP 생존 응답과 DB 준비 상태는 별개다. 작은 확인: /api/health와 /actuator/health/readiness 결과를 비교해본다.

## 별도 배포 측정 도구 연결 — 2026-11-18

localhost:9376은 FlowHook이 아니라 /Users/dalzoo/zero-downtime-lab의 Docker Express 측정 도구였다. 해당 컨테이너 안에서 http://host.docker.internal:8080/api/health를 한 번 호출해200/{"status":"UP"}를 확인했다. 측정기localhost는 측정기컨테이너 자신을 가리키므로 호스트Java대상은host.docker.internal을 사용한다. 설정·부하·재시작은 실행하지 않았다. health 성공은 이벤트전달·데이터유실없음을 증명하지 않는다. 다음 작은 실습은GET/200/1RPS/60초 연결측정이다.

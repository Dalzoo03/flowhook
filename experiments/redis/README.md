# Redis 공유 제한 실험

저장소 루트에서 `python3 experiments/redis/run.py`를 실행한다. Python 표준 라이브러리와 Docker만 필요하다. 임의 이름의 Redis 하나를 생성하고 마지막에 그 컨테이너와 전용 볼륨만 삭제한다. 사용자 Redis나 FlowHook DB에 연결하지 않는다.

두 개의 실제 프로세스를 barrier로 동시에 시작한다. 같은 합성 bucket에 각 12회 요청하고 한 window의 limit은 10이다. 첫 비교는 각 프로세스의 메모리 정수다. 두 번째 비교는 Redis Lua 한 번에 INCR와 첫 요청 PEXPIRE를 실행한다. 거절 요청도 카운터에 포함되며, 허용 여부는 증가 결과가 10 이하인지로 판정한다.

30초 window는 첫 요청 시각에 시작한다. 별도 200ms key가 실제 만료되는지도 확인한다. Redis를 정지한 다음 두 worker의 4회 요청은 허용하지 않고 defer로 분류한다. 실제 서비스의 예약 로직에 연결한 것은 아니다.

성공한 실행만 [관측 JSON](../../docs/experiments/redis-observed.json)을 기록한다. 실행 자체에 서로 다른 PID, 20/10 허용 수, TTL 존재, 만료, 장애 시 0허용/4defer 단언이 포함된다. Docker exec 비용을 포함하므로 처리량·지연시간 벤치마크로 해석하지 않는다.

학습: 프로세스별 메모리는 전역 한도를 제공하지 않는다. INCR와 EXPIRE를 나누면 그 사이 중단으로 만료 없는 key가 생길 수 있어 같은 Lua 실행에 둔다. 근거: [Redis INCR 공식 문서의 rate limiter와 Lua 예제](https://redis.io/docs/latest/commands/incr/).

작은 과제: LIMIT을 3으로 바꾸고 memory 합계 6, shared 합계 3을 관찰한다. 공유 제한을 실제 worker에 적용할 때는 프로젝트/endpoint별 bucket, 예약 시각, Redis 장애 복구 정책을 별도 설계한다.

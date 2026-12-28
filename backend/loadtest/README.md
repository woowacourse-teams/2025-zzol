# 지렁이 게임 부하 테스트

운영처럼 앱을 도커 컨테이너 두 개로 띄우고, k6로 지렁이 게임 방을 여러 개 동시에 돌린다. 같은 시나리오를 `dev`와 이 브랜치에 각각 돌려서 인스턴스별 CPU와 메모리, Valkey 명령 수, 클라이언트가 체감하는 지연을 비교하는 것이 목적이다.

## 구성

| 서비스 | 내용 | 자원 제한 |
| --- | --- | --- |
| `mysql` | MySQL 8.0, 데이터는 tmpfs | 1 CPU, 1 GB |
| `valkey` | Valkey 8, 영속화 끔. 1ms 넘게 걸린 이벤트를 기록한다(`latency-monitor-threshold 1`) | `VALKEY_CPUS`(기본 1), `VALKEY_MEMORY`(기본 512m) |
| `valkey-latency` | `valkey-cli --latency-history`로 Valkey PING 왕복을 10초 단위로 잰다. `probe` 프로필에서만 뜬다 | 0.5 CPU, 64 MB |
| `app1`, `app2` | 운영 Dockerfile(`docker/app/Dockerfile`)로 만든 앱 | `APP_CPUS`(기본 2), `APP_MEMORY`(기본 2g) |
| `app3` | 세 번째 인스턴스. `three` 프로필에서만 뜬다 | `app1`과 같다 |
| `nginx` | 앱 인스턴스 라운드로빈. 프록시 헤더와 타임아웃은 운영 `docker/nginx/conf/proxy-*.inc`를 그대로 마운트한다. `NGINX_CONF=three-instances.conf`면 `app3`까지 넣는다 | 1 CPU, 256 MB |
| `k6` | `grafana/k6:2.4.0`, `k6` 프로필에서만 뜬다 | `K6_CPUS`(기본 2), 1 GB |

앱은 `local` 프로필로 띄우고 운영과 다른 부분만 환경 변수로 덮는다. QR 저장소와 닉네임 검열이 외부 서비스 없이 도는 프로필이 `local`뿐이라서다. 덮는 값은 다음과 같다.

- 스키마는 `dev`, `prod`와 같이 Flyway로 만들고 Hibernate는 `validate`만 한다. `local` 기본값인 `ddl-auto: create`는 두 인스턴스가 서로의 테이블을 지운다.
- SQL 로그와 `coffeeshout` DEBUG 로그를 끈다. 측정값에 로그 비용이 섞이지 않게 하려는 것이다.
- Outbox 폴링 주기를 운영값(500ms)으로 되돌린다.
- `V34` 마이그레이션이 읽는 `USER_EMAIL_ENCRYPTION_KEY`, `USER_EMAIL_HMAC_KEY`와 기동 시 검사하는 `GEMINI_ZZOL_BOT_API_KEY`에는 더미 값을 넣는다.

## 시나리오

방마다 다음 순서로 진행한다(`k6/worm-game.js`).

1. `setup()`에서 방을 만들고 나머지 플레이어를 REST로 참가시킨다.
2. 플레이어마다 VU 하나가 SockJS의 raw WebSocket 경로(`/ws/{3자리}/{임의값}/websocket`)로 붙어 `roomToken` 헤더로 STOMP CONNECT를 보낸다.
3. 실제 클라이언트와 같은 토픽을 구독한다. 게스트는 준비 완료를 보내고, 호스트는 지렁이 게임을 고른 뒤 전원 준비가 보이면 게임을 시작한다.
4. `PLAYING`이 되면 플레이어마다 0.1초마다 조향을 보낸다. 아레나 반지름의 40% 밖이면 중심으로 가고, 안쪽이면 제자리에서 원을 그린다. 게임이 끝나거나 `DURATION`이 지나면 연결을 닫는다.

`ROUTING`으로 플레이어가 어느 인스턴스에 붙을지 정한다.

- `owner`(기본): 방을 번갈아 `app1`, `app2`에 만들고, 그 방의 REST와 WebSocket은 모두 방을 만든 인스턴스로 직접 보낸다. 분산 연결을 넣기 전의 빌드도 돌릴 수 있는 배치다.
- `lb`: 방 생성만 `app1`, `app2`에 번갈아 보내 방을 고르게 나누고, 참가와 WebSocket은 모두 `nginx`를 거친다. 한 방의 플레이어가 서로 다른 인스턴스에 붙는다. 인스턴스 여러 대를 로드 밸런서 뒤에 둔 배치다.

## 측정 항목

| 지표 | 뜻 |
| --- | --- |
| `steer_rtt` | 조향 `seq=N`을 보낸 뒤, 내 지렁이의 `lastSeq >= N`인 델타를 받기까지 걸린 시간 |
| `delta_interval` | 델타 수신 간격. 틱이 20Hz라 50ms가 정상이다 |
| `delta_tick_gaps` | 받은 델타의 `tick`이 직전보다 2 이상 건너뛴 횟수 |
| `steer_acked` | 보낸 조향 중 델타로 반영이 확인된 비율. 1초 넘게 확인되지 않으면 실패로 센다 |
| `ws_msgs_*` | 종류별 수신 메시지 수(델타, 스냅샷, 상태, 방 토픽, 에러 큐) |
| `ws_connect_time`, `ws_connect_failures`, `stomp_errors` | STOMP CONNECTED까지 걸린 시간, 소켓 오류, STOMP ERROR 프레임 수 |
| `room_join_failures`, `game_reached_playing` | 참가 실패 수, `PLAYING`까지 간 플레이어 비율 |
| `{인스턴스}_cpu_cores`, `{인스턴스}_heap_mb` | 테스트 중 2초마다 actuator에서 읽은 CPU 사용 코어 수와 힙 사용량 |

서버 쪽 누적값은 `setup()`과 `handleSummary()`에서 한 번씩 읽어 차이를 낸다. 앱은 actuator의 `process.cpu.time`을 쓴다. Valkey는 `setup()` 첫머리에 `CONFIG RESETSTAT`과 `LATENCY RESET`으로 통계를 비운 뒤 `INFO everything`과 `LATENCY LATEST`를 읽는다.

### Valkey 부하를 보는 법

Valkey는 명령을 메인 스레드 하나가 차례로 처리한다. 그래서 명령 수보다 메인 스레드가 얼마나 바빴는지와, 명령이 얼마나 기다렸는지를 본다. 명령 수는 기준으로 쓰지 않는다. Lua 스크립트 안의 `XADD`, `PEXPIRE`도 따로 세지고, 연결을 맺을 때 나가는 `HELLO` 같은 가벼운 명령이 섞이기 때문이다.

| 지표 | 출처 | 읽는 법 |
| --- | --- | --- |
| main thread busy | `eventloop_duration_sum` 증가분 ÷ 측정 구간 | 메인 스레드가 일한 시간 비율. 100%에 닿으면 그 뒤로는 명령이 줄을 선다. 70%를 위험선으로 본다 |
| server-side latency | `INFO latencystats`의 명령별 p50, p99, p99.9 | 명령 하나를 실행하는 데 걸린 시간. 줄 선 시간은 들어가지 않는다 |
| latency spikes | `LATENCY LATEST` | 1ms 넘게 걸린 이벤트 종류와 최댓값 |
| PING 왕복 | `valkey-latency`의 `--latency-history` | 줄 선 시간까지 들어간 왕복. k6 안에서 재면 k6가 바쁠 때 수십~수백 ms로 부풀어서 따로 띄운 프로세스로 잰다 |
| net out | `total_net_output_bytes` | 브로드캐스트는 구독하는 인스턴스 수만큼 복사돼 나가므로 인스턴스를 늘리면 같이 는다 |
| new connections | `total_connections_received` | 초당 새 연결 수. 블로킹 `XREAD`를 폴링마다 새 연결로 보내는 리스너가 있으면 메시지 수에 비례해 는다 |

## 실행

먼저 대상 워크트리에서 jar를 만든다.

```bash
./gradlew :app:bootJar
```

이 브랜치를 띄우고 돌린다. 명령은 모두 `backend/loadtest`에서 실행한다.

```bash
BUILDX_BAKE_ENTITLEMENTS_FS=0 docker compose -p loadtest up -d --build --wait
ROOMS=2 PLAYERS=4 DURATION=30s LABEL=single-owner docker compose -p loadtest run --rm k6 run k6/worm-game.js
docker compose -p loadtest down -v
```

`BUILDX_BAKE_ENTITLEMENTS_FS=0`은 빌드 컨텍스트(`app/build/libs`) 밖에 있는 운영 Dockerfile을 읽도록 허락하는 값이다. 이미지를 이미 만들었다면 `--build`와 함께 빼도 된다.

다른 빌드를 돌릴 때는 그 브랜치를 체크아웃한 워크트리의 `backend` 경로를 `APP_SRC`로 넘긴다. jar는 그 워크트리에서 먼저 만들어 둔다. `APP_TAG`를 빌드마다 다르게 주면 이미지가 따로 남아서, 다음에는 `--build` 없이 바로 띄울 수 있다. 아래는 `dev`, 방별 이벤트 스트림을 넣기 전의 이 브랜치, 넣은 뒤의 이 브랜치를 차례로 비교하는 예다.

```bash
WT=<빌드별 워크트리를 둔 경로>
for build in dev shared events; do
  BUILDX_BAKE_ENTITLEMENTS_FS=0 APP_SRC=$WT/wt-$build/backend APP_TAG=$build docker compose -p loadtest up -d --build --wait
  ROOMS=2 PLAYERS=4 DURATION=30s LABEL=$build docker compose -p loadtest run --rm k6 run k6/worm-game.js
  docker compose -p loadtest down -v
done
```

빌드마다 `down -v`로 MySQL과 Valkey를 비운다. 앞 빌드가 남긴 스트림과 키가 다음 측정에 섞이지 않게 하려는 것이다.

nginx를 거치게 하려면 `ROUTING=lb`를 더한다.

```bash
ROUTING=lb ROOMS=2 PLAYERS=4 DURATION=30s docker compose -p loadtest run --rm k6 run k6/worm-game.js
```

분산 연결을 넣기 전의 빌드는 `lb`에서 다른 인스턴스로 간 참가 요청이 404로 실패하고(`room_join_failures`), 소유하지 않은 인스턴스에 붙은 플레이어는 게임 상태와 델타를 받지 못한다(`game_reached_playing`). 분산 연결을 넣은 빌드는 방을 가지지 않은 인스턴스가 REST 요청을 소유 인스턴스로 넘기고, 알림을 모든 인스턴스가 받아 전달하므로 `lb`에서도 돈다.

| 환경 변수 | 기본값 | 뜻 |
| --- | --- | --- |
| `ROOMS` | 2 | 동시에 돌릴 방 수 |
| `PLAYERS` | 4 | 방당 인원(2~9) |
| `DURATION` | 60s | 조향을 보내는 최대 시간. 게임이 먼저 끝나면 그때 멈춘다 |
| `ROUTING` | owner | `owner` 또는 `lb` |
| `TARGETS` | `http://app1:8080,http://app2:8080` | 앱 인스턴스 주소. `owner`의 방 배치와 서버 지표 수집에 쓴다 |
| `LB_URL` | `http://nginx:80` | `lb`일 때 쓰는 주소 |
| `LABEL` | current | 결과 파일 이름과 요약 머리말 |
| `STEER_RTT_P99_MS` | 300 | `steer_rtt` p99 임계값 |
| `DELTA_INTERVAL_P99_MS` | 150 | `delta_interval` p99 임계값 |

PING 왕복을 같이 재려면 k6를 돌리기 전에 `valkey-latency`를 띄우고, 끝난 뒤 로그를 읽는다. 로그 한 줄은 `최소 최대 평균 표본수`(ms)이고 10초마다 새로 센다.

```bash
docker compose -p loadtest --profile probe up -d --force-recreate valkey-latency
ROUTING=lb ROOMS=40 PLAYERS=9 docker compose -p loadtest run --rm k6 run k6/worm-game.js
docker compose -p loadtest logs --no-log-prefix valkey-latency | awk 'NF==4 {if ($2>max) max=$2} END {print "max", max, "ms"}'
```

인스턴스 세 대로 돌릴 때는 `three` 프로필과 nginx 설정을 바꾸고 `TARGETS`에 `app3`을 더한다. nginx가 `app3`보다 먼저 뜨면 주소를 못 찾으므로 한 번 다시 띄운다.

```bash
NGINX_CONF=three-instances.conf docker compose -p loadtest --profile three up -d --wait
NGINX_CONF=three-instances.conf docker compose -p loadtest restart nginx
TARGETS=http://app1:8080,http://app2:8080,http://app3:8080 ROUTING=lb ROOMS=40 PLAYERS=9 \
  docker compose -p loadtest run --rm k6 run k6/worm-game.js
```

### Valkey 한계 찾기

앱과 k6가 한 장비에 같이 뜨면 Valkey가 바빠지기 전에 앱과 k6가 먼저 CPU를 다 쓴다. 그래서 Valkey 한계는 앱 없이 따로 잰다. `k6/valkey-capacity.js`는 지렁이 게임 방 하나가 Valkey에 보내는 명령을 방 수만큼 흉내 낸다. 방 하나의 양은 위 시나리오를 돌려 잰 값이다.

| 흉내 내는 것 | 초당 | 크기 |
| --- | --- | --- |
| 조향 입력(이벤트 스트림 Lua `EVALSHA`) | 90 | 약 330B |
| 델타(`PUBLISH room:outbound:transient`) | 20 | 1,580B |
| 주기 스냅샷(같은 채널) | 0.1 | 142KB |
| 일반 알림(`XADD room:outbound`) | 0.75 | 1,250B |
| 인스턴스별 이벤트 스트림 읽기 | 쉬지 않음 | `XREAD COUNT 100 BLOCK 100`, 자기 몫의 방 키 전부 |

구독자는 k6 확장에 `SUBSCRIBE`가 없어서 `valkey-cli` 컨테이너로 인스턴스 수만큼 띄운다.

```bash
VALKEY_MEMORY=3g docker compose -p capacity up -d valkey
for i in 1 2; do
  docker run -d --name cap-sub$i --network capacity_default valkey/valkey:8 \
    sh -c 'valkey-cli -h valkey SUBSCRIBE room:outbound:transient > /dev/null'
done
K6_CPUS=6 INSTANCES=2 ROOMS=300 DURATION=40s docker compose -p capacity run --rm k6 run k6/valkey-capacity.js
docker rm -f cap-sub1 cap-sub2 && docker compose -p capacity down -v
```

요약은 `results/capacity-r{ROOMS}-i{INSTANCES}.txt`에 남는다. `dropped iterations`가 늘거나 `room events read`가 보낸 조향 수(`ROOMS × 90 × 초`)에 못 미치면 k6가 따라가지 못한 것이다. 그 구간의 수치는 Valkey 한계가 아니라 k6 한계다.

## 결과 읽기

요약은 화면에 찍히고 `results/{LABEL}-{ROUTING}-summary.txt`, `.json`에 남는다. JSON에는 k6의 전체 지표도 들어 있다.

```text
== worm-game [events] routing=owner rooms=2 players=4 duration=30s targets=app1,app2
-- client (ms)          avg     p50     p95     p99     max     count
steer round trip          33.2    34.0    54.0    60.8    70.0      1824
delta inter-arrival       50.0    50.0    53.0    55.0    57.0      3700
...
-- servers (window 31.3s)
app1     cpu 9.8s, avg 0.31 cores, sampled avg/max 0.36/1.42 cores, heap avg/max 326/558 MB
valkey   cpu 0.24s, 9590 commands (306/s), net in/out 1.11/0.77 MB, memory 3.1 MB
valkey top commands: xread 2149, evalsha 2006, xadd 1975, pexpire 1946, client|setinfo 742, hello 371, ...
-- thresholds
ok   steer_rtt p(99)<300
```

- `client`의 `steer round trip`은 스트림 발행, 소비, 다음 틱, 브로드캐스트를 모두 거친 값이라 틱 주기(50ms) 안쪽에서 흔들린다. 부하가 늘어 처리가 밀리면 p99가 먼저 오른다.
- `delta inter-arrival`이 50ms에서 벗어나거나 `delta tick gaps`가 생기면 틱 스케줄러나 아웃바운드 채널이 밀린 것이다.
- `servers`의 `cpu`와 `avg`는 측정 구간 전체의 누적값이고, `sampled`는 2초 간격 표본이다. 두 브랜치를 비교할 때는 `ROOMS`, `PLAYERS`, `DURATION`을 같게 두고 `cpu`와 Valkey `commands`를 본다.
- `valkey top commands`는 측정 구간 동안 늘어난 호출 수다. 방이 늘 때 어떤 명령이 같이 느는지 보면 된다.
- 임계값을 하나라도 넘으면 k6가 0이 아닌 종료 코드로 끝난다.

## 한계

- 메시지가 많아지면 k6가 먼저 병목이 된다. 방 하나에 9명이면 델타만 초당 180건을 받는다. k6 컨테이너의 CPU가 `K6_CPUS`에 닿으면 지연 수치는 서버가 아니라 k6를 잰 것이다. `docker stats`로 k6 컨테이너를 같이 보고, 모자라면 `K6_CPUS`를 올린다.
- 방 하나는 게임을 한 판만 한다. 같은 게임을 대기열에 두 번 넣을 수 없어서다. 부하를 오래 유지하려면 방을 늘린다. 4인 방을 30초 돌렸을 때는 게임이 끝나기 전에 `DURATION`에 먼저 닿았다.
- `k6/x/redis`는 k6 확장이라 첫 실행 때 k6가 확장을 넣은 바이너리를 내려받는다. 인터넷이 필요하고, 받은 바이너리는 `k6-home` 볼륨에 남는다.
- `valkey-capacity.js`는 연결 수십 개로 명령을 하나씩 보낸다. 앱은 인스턴스마다 연결 하나에 명령을 몰아 보내므로 Valkey가 한 번에 여러 명령을 읽는다. 방이 적을 때는 흉내 낸 쪽의 main thread busy가 실제보다 2~3배 높게 나온다.
- 서버 누적값의 측정 구간에는 `setup()`의 방 생성과 종료 직후까지 들어간다. 두 브랜치에 똑같이 들어가므로 비교에는 지장이 없다.
- 운영 nginx의 `limit_req` 영역은 옮기지 않았다. 부하 테스트는 IP 하나에서 오므로 그대로 두면 바로 429가 난다.
- 컨테이너 메모리는 k6에서 읽지 않는다. 컨테이너 단위 메모리가 필요하면 테스트 중에 `docker stats`를 함께 본다.

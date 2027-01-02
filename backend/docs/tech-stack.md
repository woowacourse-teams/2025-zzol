# 기술 스택 & 처리 흐름

## 기술 스택

| 분류         | 기술                                            |
|------------|-----------------------------------------------|
| 프레임워크      | Spring Boot 4.1.1, Java 21                    |
| 실시간 통신     | WebSocket (STOMP) + SockJS                    |
| 메시징        | Redis Stream                                  |
| 캐시 / 분산 락  | Valkey(Redis) + Redisson                      |
| 영속성        | Spring Data JPA + QueryDSL, MySQL 8.0         |
| DB 마이그레이션  | Flyway                                        |
| 서킷 브레이커    | Resilience4j                                  |
| 관찰 가능성     | Micrometer + Prometheus, OpenTelemetry(Tempo) |
| 외부 스토리지    | Oracle Object Storage (QR 코드)                 |
| 테스트        | JUnit Jupiter 6, AssertJ, TestContainers      |

---

## Redis Stream 처리 흐름

```text
[클라이언트 WebSocket]
      │ 메시지 전송 (/app/...)
      ▼
[ui/ Handler]
  커맨드를 받아 BaseEvent 구현체(record) 생성
      │
      ▼
[StreamPublisher.publishAsync(StreamKey, BaseEvent)]
  JSON 직렬화 + 현재 트레이스 컨텍스트를 traceparent 필드로 주입 후 XADD
  XADD 응답을 기다리지 않고 CompletableFuture를 돌려준다 (Handler는 이 future를 반환)
  레코드 구조: MapRecord {payload: <이벤트 JSON>, traceparent: <W3C 헤더>}
      │
      ▼
[Redis Stream (Valkey)]
  방 범위 이벤트(RoomScopedEvent)는 방별 이벤트 스트림 room:{joinCode}:events에 적재 (ADR-0041)
  나머지 이벤트는 StreamKey 별로 독립된 스트림으로 적재
      │
      ▼
[RoomEventSubscriber / RedisStreamListenerStarter]
  방 이벤트 스트림: StreamMessageListenerContainer 하나에 소유한 방마다 구독을 두고, 구독마다 스레드 하나가 읽고 처리한다
  나머지 스트림: StreamKey별 StreamMessageListenerContainer + 전용 ThreadPool로 폴링
  payload JSON 역직렬화 → @JsonTypeInfo로 구체 타입 복원
  traceparent 필드에서 컨텍스트 복원 → consumer span 스코프 안에서 디스패치
      │
      ▼
[EventDispatcher.handle(streamKey, BaseEvent)]
  방에 속한 이벤트(RoomScopedEvent)는 그 방을 소유한 인스턴스만 처리하고, 나머지 인스턴스는 건너뛴다 (ADR-0041)
  ResolvableType으로 Consumer<이벤트타입> 빈을 모두 조회해 순서대로 팬아웃 실행
  한 Consumer의 실패가 나머지 Consumer의 수신을 막지 않는다
      │
      ▼
[Consumer<T> 구현체 (infra/messaging/consumer/)]
  application service 호출
      │
      ▼
[Application Service → Domain → Notifier]
  도메인 처리 후 LoggingSimpMessagingTemplate으로 알림
      │
      ▼
[OutboundRelay (ADR-0041)]
  방 토픽 알림은 그 방을 가진 인스턴스만 보낸다. 소유자 ID가 Valkey의 값과 다르면 버린다 (ADR-0042)
  상태 알림·사용자 큐: room:outbound 스트림 / 일시 알림: room:outbound:transient Pub/Sub
  모든 인스턴스가 받아 deliverLocally로 자기 브로커에 넣는다 → 그 인스턴스에 붙은 클라이언트
```

### StreamPublisher & Consumer 구조

- 모든 이벤트는 `BaseEvent`를 구현하는 record로 정의한다
- WebSocket Handler(`@MessageMapping`)는 `StreamPublisher.publishAsync(StreamKey, BaseEvent)`로 발행하고, 돌려받은 `CompletableFuture`를 그대로 반환한다. StreamKey로 설정(max-length, thread-pool)을 자동 적용한다 ([ADR-0039](adr/0039-websocket-handler-async-stream-publish.md))
  - XADD 응답을 기다리지 않으므로 Inbound 스레드를 붙잡지 않는다. 클라이언트 응답은 Consumer가 따로 보낸다
  - Inbound 스레드는 1개다. 모든 세션의 메시지를 차례로 처리하므로 Handler는 메모리 작업과 발행만 한다. DB나 Redis 호출, 상태를 바꿔 알림이 나가는 작업은 Consumer로 보낸다 ([ADR-0040](adr/0040-websocket-inbound-single-thread.md))
  - 발행이 나중에 실패하면 Spring이 반환된 future의 실패를 `@MessageExceptionHandler`로 넘겨 보낸 사용자에게 에러를 보낸다. future를 반환하지 않으면 실패 알림이 사라지므로 ArchUnit `WebSocketHandlerArchitectureTest`가 반환을 강제한다
  - 응답을 기다리는 명령 수는 `RedisConfig`가 Lettuce `requestQueueSize`로 커넥션마다 10,000건까지 둔다. 넘으면 Lettuce가 바로 실패시키고, 이 실패도 위와 같이 보낸 사용자에게 알린다
  - XADD 왕복 시간은 `redis.stream.publish.async.duration`으로 본다. 실패 수는 그중 `outcome=error`의 count다
- WebSocket Handler가 아닌 경로는 동기 `StreamPublisher.publish(...)`를 그대로 쓴다. Outbox 릴레이처럼 발행 성공을 확인해야 하는 경로, Application Service, 이벤트 리스너, Consumer가 여기에 해당한다
- Consumer는 `java.util.function.Consumer<구체이벤트타입>`을 구현하고 `@Component` 등으로 스프링 빈으로 등록해야 한다. `EventDispatcher`가 이벤트 타입으로 스프링 컨텍스트에서 빈을 조회하는 구조이므로, 빈 등록이 없으면 소비가 일어나지 않는다. 같은 타입의 Consumer가 여럿이면 전부 호출한다(ADR-0025)
- 순서 보장이 필요한 스트림(카드 선택 등)은 `core-size: 1` 단일 스레드, 브로드캐스트성 스트림은 공용 concurrent 풀을 사용한다
- 방 범위 이벤트는 넘긴 `StreamKey`와 상관없이 방 이벤트 스트림으로 간다. 같은 방의 이벤트는 종류가 달라도 발행 순서대로 처리하고, 다른 방끼리는 동시에 처리한다. 한 번에 읽는 수와 읽기 대기 시간은 `redis.room-events` 설정을 따른다 ([ADR-0041](adr/0041-room-single-owner-instance.md))
- 방 이벤트 스트림에는 길이 제한이 없다. `RoomSnapshotService`가 1초마다 소유한 방의 상태를 `room:{joinCode}:snapshot`에 저장하면서, 스냅샷에 반영된 이벤트를 스트림에서 지운다. 소유자가 사라지면 다른 인스턴스가 스냅샷으로 방을 되살리고 그 뒤의 이벤트부터 이어서 처리한다 ([ADR-0043](adr/0043-room-snapshot-replay.md))

---

## MySQL 처리 흐름

JPA Entity와 도메인 객체를 분리하여 영속성 관심사가 도메인을 오염시키지 않도록 한다.

```text
[Application Service]
      │ 값객체(JoinCode 등)로 조회 요청
      ▼
[QueryService]
  JpaRepository로 조회 → Entity → 도메인 객체 변환
      │
      ▼
[Domain Service]
  순수 도메인 로직 수행
      │
      ▼
[영속성 저장]
  도메인 객체 → Entity 변환 후 JpaRepository.save()
```

복잡한 조회(대시보드, 통계)는 QueryDSL로 타입 안전하게 처리한다.

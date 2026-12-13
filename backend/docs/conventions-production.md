# 프로덕션 코드 컨벤션

## 네이밍

### 계층별 클래스 네이밍

| 계층                  | 패턴                                       | 예시                               |
|---------------------|------------------------------------------|----------------------------------|
| Application Service | `{Domain}Service`                        | `CardGameService`                |
| 플로우 오케스트레이터         | `{Domain}FlowOrchestrator`               | `CardGameFlowOrchestrator`       |
| WebSocket 알림        | `{Domain}Notifier`                       | `CardGameNotifier`               |
| Application 커맨드 서비스   | `{Domain}CommandService`                 | `CardGameCommandService`         |
| WebSocket 컨트롤러      | `{Domain}WebSocketController`            | `RoomWebSocketController`        |
| 커맨드 핸들러             | `{Action}CommandHandler`                 | `SelectCardCommandHandler`       |
| Redis Consumer      | `{Event}Consumer`                        | `SelectCardCommandEventConsumer` |
| 도메인 이벤트             | `{Action}CommandEvent` / `{Domain}Event` | `SelectCardCommandEvent`         |
| JPA 엔티티             | `{Domain}Entity`                         | `RoomEntity`                     |
| ErrorCode           | `{Domain}ErrorCode`                      | `CardGameErrorCode`              |
| 요청 객체               | `{Action}Request` / `{Action}Message`    | `RoomEnterRequest`               |

### WebSocket 컨트랙트 어노테이션

WebSocket 메시지를 발행하는 메서드에는 반드시 아래 어노테이션을 붙여야 한다.
어노테이션이 누락되면 카탈로그에 빠지고, `/topic/` 발행 상수가 있는데 `@WsTopic` 이 없으면 `WsCatalogContractTest` 가 실패한다. FE 는 그 카탈로그에서 생성한 `wsContract.ts` 와 `ws-openapi.json` 으로 destination 과 payload 를 컴파일 시점에 검사한다(ADR-0037).

| 어노테이션        | 사용 위치                                                  | 설명                             |
|--------------|--------------------------------------------------------|--------------------------------|
| `@WsTopic`   | `convertAndSend` 로 토픽을 브로드캐스트하는 메서드                    | 응답 토픽 경로와 페이로드 타입 선언           |
| `@WsQueue`   | `convertAndSendToUser` 로 개인 큐에 전송하는 메서드                | 큐 경로(`/queue/...`)와 페이로드 타입 선언 |
| `@WsReceive` | `@MessageMapping` 핸들러 중 Redis Stream 으로 비동기 응답이 나가는 경우 | send→topic 인과 관계 선언            |

`@WsTopic.path` 는 `/topic/` prefix 를 제외한 상대 경로를 적는다 (예: `/room/{joinCode}`).
`@WsQueue.path` 는 `/queue/` 를 포함한 경로를 적는다 (예: `/queue/friends/requests`).

payload record 에서 null 을 넘기는 컴포넌트에는 `@Nullable`(jspecify)을 단다. 카탈로그가 그 표시로 FE 타입을 `field?: T | null` 로 내고, 표시가 없으면 non-null 로 생성된다. enum 값은 `String` 으로 지우지 않고 enum 타입 그대로 둔다. 지우면 FE 에서 `string` 이 되어 값 검사가 안 된다.

### 값 객체(Value Object)

도메인의 식별자와 핵심 개념은 record로 정의한다. 원시 타입(`String`, `int`)을 도메인 메서드 시그니처에 그대로 노출하지 않는다.

---

## 코드 작성 원칙

각 항목의 **강제 주체**를 괄호로 적는다. `PMD`는 CI에서 자동 판정하고(룰셋: `config/pmd/ruleset-main.xml`,
근거: [ADR-0036](adr/0036-static-analysis-lint-stack.md)), 나머지는 리뷰가 본다.

- 클래스는 단일 책임을 갖는다. 변경 이유가 두 가지 이상이라면 클래스를 분리한다 (리뷰)
- 인스턴스 변수는 가능한 한 `final`로 선언한다 (리뷰 — JPA 엔티티는 non-final이 필수라 기계 판정 불가)
- 메서드 블록 내 지역 변수에는 `final`을 붙인다. 매개변수에는 붙이지 않는다 (리뷰 — 위반 1,346곳이라 규칙화는 별도 이슈)
- `if-else` 사용을 지양하고 early return으로 중첩을 줄인다 (**PMD** `NoElseAfterReturn` — then이 `return`/`throw`로 끝나는 경우)
- 들여쓰기 깊이가 깊어지면 메서드로 분리한다. 한 메서드는 한 가지 추상화 수준의 일만 한다
  (**PMD** `MaxNestingDepth`(현재 3, 목표 2)·`NcssCount`(현재 문장 25, 목표 20))
- `@Autowired` 필드 주입 대신 생성자 주입을 쓴다 (**PMD** `NoFieldInjection` — 테스트 소스는 제외)
- 표준 출력(`System.out`)·`printStackTrace` 대신 로거를 쓴다 (**PMD**)
- 도메인 계층에서 `catch (Exception)`으로 뭉뚱그리지 않는다 (**PMD** `NoGenericCatchInDomain` — application 경계는 제외)
- 외부 의존성(시간, 랜덤, I/O)은 파라미터로 주입받아 테스트에서 제어 가능하게 만든다
- 사이드 이펙트가 있는 로직과 계산 로직을 분리한다
- 서비스는 트랜잭션 스크립트 패턴이 되지 않도록 한다. 비즈니스 로직은 도메인 객체 안에 두고, 서비스는 도메인 객체를 조합하는 역할만 담당한다
- 상태 변경 메서드는 결과를 반환하여 테스트에서 검증 가능하게 한다

---

## 예외 처리

- 모든 도메인 에러코드는 `ErrorCode` 인터페이스를 구현하는 enum으로 정의한다
- 모든 커스텀 예외는 `CoffeeShoutException`을 상속한다

```text
CoffeeShoutException (abstract)
├── BusinessException        — 도메인 규칙 위반, 잘못된 상태, 존재하지 않는 엔티티 등 비즈니스 로직 예외
├── InfrastructureException  — Redis, DB 등 외부 인프라 연동 오류
└── SystemException          — 시스템 레벨 예외
```

---

## 도메인 이벤트 작성

- 이벤트는 record로 정의하고 `BaseEvent`를 구현한다
- 방의 상태를 읽거나 바꾸는 이벤트는 `BaseEvent` 대신 `RoomScopedEvent`를 구현한다. 그 방을 소유한 인스턴스만 처리한다. `BaseEvent`로 두면 모든 인스턴스가 처리한다. `joinCode`를 가진 이벤트가 `RoomScopedEvent`가 아니면 ArchUnit이 막는다 ([ADR-0041](adr/0041-room-single-owner-instance.md))
- UUID인 `eventId`와 `Instant.now()` 값인 `timestamp`는 보조 생성자 또는 `of()` 같은 정적 팩토리가 채운다. 호출자는 도메인 필드만 넘긴다
- 분산 추적은 인프라 경계(`StreamPublisher`/`RedisStreamListenerStarter`)가 W3C `traceparent` 캐리어로 자동 전파한다. 이벤트에 트레이싱 코드를 넣지 않는다 ([ADR-0021](adr/0021-trace-propagation-traceparent.md))

> **외부 의존성 주입 원칙과의 관계**: `eventId`·`timestamp`는 "이벤트가 생성된 사실 자체"를 기록하는 메타데이터이므로, 비즈니스 로직 테스트의 격리 대상이 아니다. 이벤트 생성 시점이 테스트에 영향을 준다면 이벤트 객체 자체보다 그것을 소비하는 쪽의 설계를 먼저 검토한다.

---

## 설정 관리

타이밍, 스레드풀 크기 등 조정 가능한 값은 `game.yml`, `service.yml` 같은 `app/src/main/resources/config/<영역>.yml`에 선언하고 `@ConfigurationProperties`로 바인딩한다. `application.yml`은 이 파일들을 import만 한다. 하드코딩하지 않는다.

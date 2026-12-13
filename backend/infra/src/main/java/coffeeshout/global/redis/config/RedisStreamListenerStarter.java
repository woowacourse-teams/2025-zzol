package coffeeshout.global.redis.config;

import coffeeshout.global.redis.BaseEvent;
import coffeeshout.global.redis.EventDispatcher;
import coffeeshout.global.redis.EventTypeName;
import coffeeshout.global.redis.config.RedisStreamProperties.StreamConfig;
import coffeeshout.global.redis.stream.StreamRecordFields;
import coffeeshout.global.redis.stream.StreamTracePropagator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamMessageListenerContainerOptions;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamReadRequest;
import org.springframework.data.redis.stream.Subscription;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@DependsOn("redisStreamThreadPoolConfig")
public class RedisStreamListenerStarter {

    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final RedisStreamProperties properties;
    private final RedisConnectionFactory redisConnectionFactory;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper redisObjectMapper;
    private final EventDispatcher eventDispatcher;
    private final StreamTracePropagator streamTracePropagator;
    private final ApplicationContext applicationContext;
    private final RedisStreamContainerRegistry containerRegistry;
    private final MeterRegistry meterRegistry;
    // 스트림별 소비 카운터. 리스너를 만든 스트림에만 생기므로 이 맵의 키 집합이 곧
    // RedisStreamConsumptionStalled 룰의 대상이다(#1744).
    private final Map<String, Counter> consumedCounters = new ConcurrentHashMap<>();
    // 스트림별로 최근에 받은 eventId. 같은 이벤트가 레코드 둘로 들어와도 한 번만 실행하려고 둔다(#1938).
    // 인스턴스마다 모든 이벤트를 한 번씩 적용해야 하므로 Redis가 아니라 인스턴스 메모리에 둔다.
    private final Map<String, RecentEventIds> recentEventIds = new ConcurrentHashMap<>();
    private final Map<String, Counter> duplicatedCounters = new ConcurrentHashMap<>();

    public RedisStreamListenerStarter(
            RedisStreamProperties properties,
            RedisConnectionFactory redisConnectionFactory,
            StringRedisTemplate stringRedisTemplate,
            @Qualifier("redisObjectMapper") ObjectMapper redisObjectMapper,
            EventDispatcher eventDispatcher,
            StreamTracePropagator streamTracePropagator,
            ApplicationContext applicationContext,
            RedisStreamContainerRegistry containerRegistry,
            MeterRegistry meterRegistry) {
        this.properties = properties;
        this.redisConnectionFactory = redisConnectionFactory;
        this.stringRedisTemplate = stringRedisTemplate;
        this.redisObjectMapper = redisObjectMapper;
        this.eventDispatcher = eventDispatcher;
        this.streamTracePropagator = streamTracePropagator;
        this.applicationContext = applicationContext;
        this.containerRegistry = containerRegistry;
        this.meterRegistry = meterRegistry;
    }

    @PostConstruct
    public void streamContainers() {
        if (properties.keys() == null) {
            log.warn("Redis Stream 설정이 없습니다. 리스너를 시작하지 않습니다.");
            return;
        }

        for (Map.Entry<String, StreamConfig> entry : properties.keys().entrySet()) {
            final String streamKey = entry.getKey();
            final StreamConfig streamConfig = entry.getValue();

            // 작업 큐 스트림(컨슈머 그룹 전용)은 브로드캐스트 리스너를 만들지 않는다.
            // 여기에 리스너를 만들면 전 인스턴스가 소비해 단일 처리 경로가 깨진다(#1610).
            if (!streamConfig.isListenerEnabled()) {
                log.info("브로드캐스트 리스너를 생성하지 않습니다 (컨슈머 그룹 전용 스트림): {}", streamKey);
                continue;
            }

            final StreamMessageListenerContainer<String, MapRecord<String, String, String>> container =
                    createContainer(redisConnectionFactory, findExecutor(streamKey, streamConfig), streamConfig);

            // 리스너를 만드는 자리에서 소비 카운터도 만든다. 등록 조건을 따로 두면 둘이 어긋나
            // 소비 경로 없는 스트림에 시계열이 생기고, 정지 룰이 그 스트림에서 영구 발화한다.
            // 0으로 미리 노출하는 이유는 Prometheus rate()가 시계열의 첫 샘플을 증가로 세지 않아서다.
            consumedCounters.computeIfAbsent(streamKey, this::registerConsumedCounter);
            duplicatedCounters.computeIfAbsent(streamKey, this::registerDuplicatedCounter);

            // start/await 이전에 등록한다 — await 실패로 기동이 중단돼도
            // 이미 start된 컨테이너가 레지스트리의 @PreDestroy stop 대상에 포함된다
            containerRegistry.register(streamKey, container);

            final Subscription subscription = container.register(buildReadRequest(streamKey), this::onMessage);
            container.start();
            awaitSubscriptionStart(streamKey, subscription);
        }
    }

    // 폴링 태스크 시작을 보장한 뒤 기동을 완료한다. Stream은 메시지 흐름의 필수 경로이므로
    // 구독 없는 기동은 무의미하다 — 실패 시 fail-fast (ADR-0022)
    void awaitSubscriptionStart(String streamKey, Subscription subscription) {
        final Duration timeout = properties.commonSettings().subscriptionStartTimeout();
        try {
            if (!subscription.await(timeout)) {
                throw new IllegalStateException(
                        "Redis Stream 구독이 제한 시간 내에 시작되지 않았습니다 (공유 스레드풀 core-size가 " + "스트림 수보다 작은지 확인): " + streamKey);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Redis Stream 구독 시작 대기 중 인터럽트가 발생했습니다: " + streamKey, e);
        }
    }

    private Executor findExecutor(String streamKey, StreamConfig streamConfig) {
        if (streamConfig.isUseSharedThreadPool()) {
            return applicationContext.getBean(
                    RedisStreamThreadPoolConfig.convertBeanName(streamConfig.threadPoolName()), Executor.class);
        }
        return applicationContext.getBean(RedisStreamThreadPoolConfig.convertBeanName(streamKey), Executor.class);
    }

    @EventListener
    public void onContextClosed(ContextClosedEvent event) {
        stopping.set(true);
    }

    // refresh 실패 시에는 ContextClosedEvent가 발행되지 않으므로 @PreDestroy에서 stopping을 확정한다.
    // 컨테이너 일괄 stop은 RedisStreamContainerRegistry의 @PreDestroy 책임이며, 빈 파괴는 역의존
    // 순서이므로 이 플래그 설정이 레지스트리 stopAll()보다 항상 먼저 실행된다 (ADR-0022)
    @PreDestroy
    public void markStopping() {
        stopping.set(true);
    }

    // 종료 신호의 진실 공급원은 stopping 플래그다. 종료 중 폴링 오류는 커넥션 해체 과정의
    // 기대된 노이즈이므로 메시지 텍스트로 세분류하지 않는다 (라이브러리 버전업에 취약)
    private void handleStreamError(Throwable t) {
        if (stopping.get()) {
            log.debug("종료 중 Redis Stream 오류 (정상 종료 과정): {}", t.getMessage());
            return;
        }
        log.error("Redis Stream 처리 중 오류가 발생했습니다.", t);
    }

    // receive()의 기본 cancelOnError(t -> true)는 예외 1건으로 구독을 영구 중단시키므로
    // 평시에는 구독을 유지하고, 컨텍스트 종료 중에만 취소를 허용한다
    // (종료 중 취소를 막으면 파괴된 커넥션 팩토리에 폴링을 무한 재시도한다)
    StreamReadRequest<String> buildReadRequest(String streamKey) {
        return StreamReadRequest.builder(StreamOffset.create(streamKey, resolveStartOffset(streamKey)))
                .errorHandler(this::handleStreamError)
                .cancelOnError(t -> stopping.get())
                .build();
    }

    // 기동 시점 스트림의 마지막 ID부터 소비한다 (ADR-0022)
    // - fromStart(0-0): 재시작마다 잔존 메시지 전체를 리플레이한다
    // - latest($): 매 폴링이 $를 재사용해(ReadOffsetStrategy.Latest) 폴링 사이 발행분을 상시 유실한다
    // 구체 ID는 NextMessage 전략을 타므로 리플레이 없이 이후 메시지를 빠짐없이 소비하며,
    // 오프셋이 등록 시점에 고정되어 첫 XREAD 전에 발행된 메시지도 수신된다
    private ReadOffset resolveStartOffset(String streamKey) {
        final List<MapRecord<String, Object, Object>> lastRecords = stringRedisTemplate
                .opsForStream()
                .reverseRange(streamKey, Range.unbounded(), Limit.limit().count(1));
        if (lastRecords == null || lastRecords.isEmpty()) {
            return ReadOffset.from("0-0");
        }
        return ReadOffset.from(lastRecords.getFirst().getId());
    }

    void onMessage(MapRecord<String, String, String> message) {
        // 폴링이 살아 있다는 신호라 역직렬화 성공 여부보다 앞에서 센다. 파싱에 실패한 메시지도
        // Redis에서 꺼내 온 것이므로 소비다. 처리 성공 지점에서 세면, 전 메시지가 파싱에 실패하는
        // 배포에서 정지 룰이 "폴링이 멎었다"고 오진한다.
        countConsumed(message.getStream());

        final Map<String, String> fields = message.getValue();
        final String payload = resolvePayload(fields);
        if (payload == null) {
            log.error("payload 필드가 없는 레코드입니다: stream={}, recordId={}", message.getStream(), message.getId());
            return;
        }
        try {
            final BaseEvent event = redisObjectMapper.readValue(payload, BaseEvent.class);
            if (!rememberEventId(message.getStream(), event)) {
                log.warn(
                        "이미 받은 이벤트라 건너뜁니다: stream={}, recordId={}, eventId={}",
                        message.getStream(),
                        message.getId(),
                        event.eventId());
                countDuplicated(message.getStream());
                return;
            }
            streamTracePropagator.runInConsumerScope(
                    fields, EventTypeName.of(event), () -> eventDispatcher.handle(message.getStream(), event));
        } catch (JsonProcessingException e) {
            log.error("Failed to parse event: {}", payload, e);
        } catch (Exception e) {
            // EventDispatcher가 내부에서 예외를 삼키므로 평소엔 도달하지 않는 최후 안전망.
            // 재던지면 구독이 cancel될 수 있으므로 로깅만 한다 (컨슈머 그룹 미사용 — 재전달 이득 없음)
            log.error("예외가 발생했습니다.", e);
        }
    }

    // 발행 쪽 Lettuce는 재연결하면 응답을 받지 못한 XADD를 다시 보내고, Outbox도 같은 이벤트를 다시 발행할 수 있다.
    // 둘 다 레코드 ID는 다르고 eventId는 같은 레코드를 만든다. 기억하는 개수는 그 스트림의 max-length다.
    // 스트림에 남아 있을 수 있는 범위 안에서 들어온 중복을 걸러낸다.
    //
    // 반환값은 처음 받은 eventId인지다. eventId가 없는 이벤트는 가릴 수 없으므로 처음 받은 것으로 본다.
    private boolean rememberEventId(String streamKey, BaseEvent event) {
        if (event.eventId() == null) {
            return true;
        }
        return recentEventIds
                .computeIfAbsent(streamKey, key -> new RecentEventIds(properties.maxLength(key)))
                .add(event.eventId());
    }

    private void countDuplicated(String streamKey) {
        try {
            duplicatedCounters
                    .computeIfAbsent(streamKey, this::registerDuplicatedCounter)
                    .increment();
        } catch (Exception e) {
            log.warn("Redis Stream 중복 카운터 기록 실패: stream={}", streamKey, e);
        }
    }

    private Counter registerDuplicatedCounter(String streamKey) {
        return Counter.builder("redis.stream.duplicated")
                .description("이미 받은 eventId라 건너뛴 Redis Stream 메시지 수")
                .tag("stream", streamKey)
                .register(meterRegistry);
    }

    private void countConsumed(String streamKey) {
        try {
            consumedCounters
                    .computeIfAbsent(streamKey, this::registerConsumedCounter)
                    .increment();
        } catch (Exception e) {
            log.warn("Redis Stream 소비 카운터 기록 실패: stream={}", streamKey, e);
        }
    }

    private Counter registerConsumedCounter(String streamKey) {
        return Counter.builder("redis.stream.consumed")
                .description("Redis Stream에서 소비한 메시지 수")
                .tag("stream", streamKey)
                .register(meterRegistry);
    }

    private String resolvePayload(Map<String, String> fields) {
        final String payload = fields.get(StreamRecordFields.PAYLOAD);
        if (payload != null) {
            return payload;
        }
        // 구형 ObjectRecord 포맷 폴백 — 1릴리스 유지 후 제거
        return fields.get(StreamRecordFields.LEGACY_RAW);
    }

    private StreamMessageListenerContainer<String, MapRecord<String, String, String>> createContainer(
            RedisConnectionFactory redisConnectionFactory, Executor executor, StreamConfig streamConfig) {
        if (properties.commonSettings() == null) {
            throw new IllegalStateException("Redis Stream 공통 설정이 없습니다.");
        }

        // options 레벨 errorHandler는 등록하지 않는다 — read request에 없을 때의 폴백일 뿐이며,
        // 모든 구독은 buildReadRequest()를 경유해 errorHandler와 cancelOnError를 함께 설정한다 (ADR-0022)
        final StreamMessageListenerContainerOptions<String, MapRecord<String, String, String>> options =
                StreamMessageListenerContainerOptions.builder()
                        .batchSize(streamConfig.getBatchSize(properties.commonSettings()))
                        .executor(executor)
                        .pollTimeout(streamConfig.getPollTimeout(properties.commonSettings()))
                        .build();

        return StreamMessageListenerContainer.create(redisConnectionFactory, options);
    }
}

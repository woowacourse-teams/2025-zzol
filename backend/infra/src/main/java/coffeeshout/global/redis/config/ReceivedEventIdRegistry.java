package coffeeshout.global.redis.config;

import coffeeshout.global.redis.BaseEvent;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;

@Slf4j
class ReceivedEventIdRegistry {

    private final Map<String, ReceivedEventIds> receivedEventIds = new ConcurrentHashMap<>();
    private final Map<String, Counter> duplicatedCounters = new ConcurrentHashMap<>();
    private final RedisStreamProperties properties;
    private final MeterRegistry meterRegistry;

    ReceivedEventIdRegistry(RedisStreamProperties properties, MeterRegistry meterRegistry) {
        this.properties = properties;
        this.meterRegistry = meterRegistry;
    }

    void register(String streamKey) {
        duplicatedCounters.computeIfAbsent(streamKey, this::registerDuplicatedCounter);
    }

    boolean receive(String streamKey, BaseEvent event) {
        if (event.eventId() == null) {
            return true;
        }
        final boolean firstReceived = receivedEventIds
                .computeIfAbsent(streamKey, key -> new ReceivedEventIds(properties.maxLength(key)))
                .add(event.eventId());
        if (!firstReceived) {
            countDuplicated(streamKey);
        }
        return firstReceived;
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
}

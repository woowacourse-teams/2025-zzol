package coffeeshout.global.redis.stream;

import coffeeshout.global.redis.BaseEvent;
import coffeeshout.global.redis.EventDispatcher;
import coffeeshout.global.redis.EventTypeName;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class StreamRecordHandler {

    private final ObjectMapper redisObjectMapper;
    private final EventDispatcher eventDispatcher;
    private final StreamTracePropagator streamTracePropagator;
    private final MeterRegistry meterRegistry;
    // 스트림별 소비 카운터. 리스너를 만든 스트림에만 생기므로 이 맵의 키 집합이 곧
    // RedisStreamConsumptionStalled 룰의 대상이다(#1744).
    private final Map<String, Counter> consumedCounters = new ConcurrentHashMap<>();

    public StreamRecordHandler(
            @Qualifier("redisObjectMapper") ObjectMapper redisObjectMapper,
            EventDispatcher eventDispatcher,
            StreamTracePropagator streamTracePropagator,
            MeterRegistry meterRegistry) {
        this.redisObjectMapper = redisObjectMapper;
        this.eventDispatcher = eventDispatcher;
        this.streamTracePropagator = streamTracePropagator;
        this.meterRegistry = meterRegistry;
    }

    // 리스너를 만드는 자리에서 소비 카운터도 만든다. 등록 조건을 따로 두면 둘이 어긋나
    // 소비 경로 없는 스트림에 시계열이 생기고, 정지 룰이 그 스트림에서 영구 발화한다.
    // 0으로 미리 노출하는 이유는 Prometheus rate()가 시계열의 첫 샘플을 증가로 세지 않아서다.
    public void prepareCounter(String streamName) {
        consumedCounters.computeIfAbsent(streamName, this::registerConsumedCounter);
    }

    public void handle(String streamName, MapRecord<String, String, String> message) {
        // 폴링이 살아 있다는 신호라 역직렬화 성공 여부보다 앞에서 센다. 파싱에 실패한 메시지도
        // Redis에서 꺼내 온 것이므로 소비다. 처리 성공 지점에서 세면, 전 메시지가 파싱에 실패하는
        // 배포에서 정지 룰이 "폴링이 멎었다"고 오진한다.
        countConsumed(streamName);

        final Map<String, String> fields = message.getValue();
        final String payload = resolvePayload(fields);
        if (payload == null) {
            log.error("payload 필드가 없는 레코드입니다: stream={}, recordId={}", message.getStream(), message.getId());
            return;
        }
        try {
            final BaseEvent event = redisObjectMapper.readValue(payload, BaseEvent.class);
            streamTracePropagator.runInConsumerScope(
                    fields, EventTypeName.of(event), () -> eventDispatcher.handle(streamName, event));
        } catch (JsonProcessingException e) {
            log.error("Failed to parse event: {}", payload, e);
        } catch (Exception e) {
            // EventDispatcher가 내부에서 예외를 삼키므로 평소엔 도달하지 않는 최후 안전망.
            // 재던지면 구독이 cancel될 수 있으므로 로깅만 한다 (컨슈머 그룹 미사용 — 재전달 이득 없음)
            log.error("예외가 발생했습니다.", e);
        }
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
}

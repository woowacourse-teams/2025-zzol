package coffeeshout.room.infra.messaging.outbound;

import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.websocket.outbound.OutboundMessage;
import coffeeshout.websocket.outbound.OutboundRelay;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class RedisOutboundRelay implements OutboundRelay {

    private final StreamPublisher streamPublisher;
    private final ReactiveStringRedisTemplate reactiveStringRedisTemplate;
    private final ObjectMapper redisObjectMapper;

    public RedisOutboundRelay(
            StreamPublisher streamPublisher,
            ReactiveStringRedisTemplate reactiveStringRedisTemplate,
            @Qualifier("redisObjectMapper") ObjectMapper redisObjectMapper) {
        this.streamPublisher = streamPublisher;
        this.reactiveStringRedisTemplate = reactiveStringRedisTemplate;
        this.redisObjectMapper = redisObjectMapper;
    }

    @Override
    public void relay(OutboundMessage message) {
        streamPublisher
                .publishAsync(RoomStreamKey.OUTBOUND, WebSocketOutboundEvent.from(message))
                .exceptionally(e -> {
                    log.error("WebSocket 메시지를 다른 인스턴스로 보내지 못했습니다: destination={}", message.destination(), e);
                    return null;
                });
    }

    @Override
    public void relayTransient(OutboundMessage message) {
        final String json;
        try {
            json = redisObjectMapper.writeValueAsString(WebSocketOutboundEvent.from(message));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("WebSocket 메시지를 직렬화하지 못했습니다: destination=" + message.destination(), e);
        }
        reactiveStringRedisTemplate
                .convertAndSend(TransientOutboundSubscriber.CHANNEL, json)
                .subscribe(
                        receivers -> {},
                        e -> log.warn("일시 메시지를 다른 인스턴스로 보내지 못했습니다: destination={}", message.destination(), e));
    }
}

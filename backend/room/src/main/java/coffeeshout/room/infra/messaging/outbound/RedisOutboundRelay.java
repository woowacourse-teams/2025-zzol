package coffeeshout.room.infra.messaging.outbound;

import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.RoomOwnerKey;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.websocket.outbound.OutboundMessage;
import coffeeshout.websocket.outbound.OutboundRelay;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class RedisOutboundRelay implements OutboundRelay {

    // 방을 잃은 인스턴스는 밀린 틱을 몰아 보낼 수 있어 소유 확인과 발행을 한 번에 한다
    private static final RedisScript<Long> PUBLISH_IF_OWNER_SCRIPT = RedisScript.of("""
            if redis.call('HGET', KEYS[1], ARGV[1]) ~= ARGV[2] then
                return -1
            end
            return redis.call('PUBLISH', ARGV[3], ARGV[4])
            """, Long.class);

    private final StreamPublisher streamPublisher;
    private final ReactiveStringRedisTemplate reactiveStringRedisTemplate;
    private final ObjectMapper redisObjectMapper;
    private final RoomOwnership roomOwnership;

    public RedisOutboundRelay(
            StreamPublisher streamPublisher,
            ReactiveStringRedisTemplate reactiveStringRedisTemplate,
            @Qualifier("redisObjectMapper") ObjectMapper redisObjectMapper,
            RoomOwnership roomOwnership) {
        this.streamPublisher = streamPublisher;
        this.reactiveStringRedisTemplate = reactiveStringRedisTemplate;
        this.redisObjectMapper = redisObjectMapper;
        this.roomOwnership = roomOwnership;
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
    public void relayTransient(String joinCode, OutboundMessage message) {
        ownerToken(joinCode).ifPresent(token -> publishIfOwner(joinCode, token, message));
    }

    @Override
    public Optional<String> ownerToken(String joinCode) {
        return roomOwnership.token(joinCode);
    }

    private void publishIfOwner(String joinCode, String ownerToken, OutboundMessage message) {
        final String json;
        try {
            json = redisObjectMapper.writeValueAsString(WebSocketOutboundEvent.from(message));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("WebSocket 메시지를 직렬화하지 못했습니다: destination=" + message.destination(), e);
        }
        reactiveStringRedisTemplate
                .execute(
                        PUBLISH_IF_OWNER_SCRIPT,
                        List.of(RoomOwnerKey.VALUE),
                        List.of(joinCode, ownerToken, TransientOutboundSubscriber.CHANNEL, json))
                .subscribe(
                        receivers -> {},
                        e -> log.warn("일시 메시지를 다른 인스턴스로 보내지 못했습니다: destination={}", message.destination(), e));
    }
}

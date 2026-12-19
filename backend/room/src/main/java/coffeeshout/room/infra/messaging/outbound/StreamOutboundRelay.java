package coffeeshout.room.infra.messaging.outbound;

import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.websocket.outbound.OutboundMessage;
import coffeeshout.websocket.outbound.OutboundRelay;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class StreamOutboundRelay implements OutboundRelay {

    private final StreamPublisher streamPublisher;

    @Override
    public void relay(OutboundMessage message) {
        streamPublisher
                .publishAsync(RoomStreamKey.OUTBOUND, WebSocketOutboundEvent.from(message))
                .exceptionally(e -> {
                    log.error("WebSocket 메시지를 다른 인스턴스로 보내지 못했습니다: destination={}", message.destination(), e);
                    return null;
                });
    }
}

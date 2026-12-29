package coffeeshout.room.infra.messaging.outbound;

import coffeeshout.global.redis.BaseEvent;
import coffeeshout.websocket.outbound.OutboundMessage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

public record WebSocketOutboundEvent(
        String eventId, Instant timestamp, String destination, String user, String payload, String contentType)
        implements BaseEvent {

    public static WebSocketOutboundEvent from(OutboundMessage message) {
        return new WebSocketOutboundEvent(
                UUID.randomUUID().toString(),
                Instant.now(),
                message.destination(),
                message.user(),
                new String(message.payload(), StandardCharsets.UTF_8),
                message.contentType());
    }

    public OutboundMessage toMessage() {
        return new OutboundMessage(destination, user, payload.getBytes(StandardCharsets.UTF_8), contentType);
    }
}

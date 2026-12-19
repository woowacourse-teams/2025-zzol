package coffeeshout.room.infra.messaging.outbound;

import coffeeshout.global.redis.BaseEvent;
import coffeeshout.websocket.outbound.OutboundMessage;
import java.time.Instant;
import java.util.UUID;

public record WebSocketOutboundEvent(
        String eventId, Instant timestamp, String destination, String user, byte[] payload, String contentType)
        implements BaseEvent {

    public static WebSocketOutboundEvent from(OutboundMessage message) {
        return new WebSocketOutboundEvent(
                UUID.randomUUID().toString(),
                Instant.now(),
                message.destination(),
                message.user(),
                message.payload(),
                message.contentType());
    }

    public OutboundMessage toMessage() {
        return new OutboundMessage(destination, user, payload, contentType);
    }
}

package coffeeshout.room.domain.event;

import coffeeshout.global.redis.RoomScopedEvent;
import java.time.Instant;
import java.util.UUID;

public record QrCodeStatusRequestedEvent(String eventId, Instant timestamp, String joinCode)
        implements RoomScopedEvent {

    public QrCodeStatusRequestedEvent(String joinCode) {
        this(UUID.randomUUID().toString(), Instant.now(), joinCode);
    }
}

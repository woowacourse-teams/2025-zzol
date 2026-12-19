package coffeeshout.room.domain.event;

import coffeeshout.global.redis.RoomScopedEvent;
import java.time.Instant;
import java.util.UUID;

public record PlayerKickEvent(String eventId, Instant timestamp, String joinCode, String playerName)
        implements RoomScopedEvent {

    public PlayerKickEvent(String joinCode, String playerName) {
        this(UUID.randomUUID().toString(), Instant.now(), joinCode, playerName);
    }
}

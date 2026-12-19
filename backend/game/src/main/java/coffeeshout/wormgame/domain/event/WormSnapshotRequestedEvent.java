package coffeeshout.wormgame.domain.event;

import coffeeshout.global.redis.RoomScopedEvent;
import java.time.Instant;
import java.util.UUID;

public record WormSnapshotRequestedEvent(String eventId, Instant timestamp, String joinCode, String principalName)
        implements RoomScopedEvent {

    public WormSnapshotRequestedEvent(String joinCode, String principalName) {
        this(UUID.randomUUID().toString(), Instant.now(), joinCode, principalName);
    }
}

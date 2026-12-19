package coffeeshout.room.domain.event;

import coffeeshout.global.redis.RoomScopedEvent;
import java.time.Instant;
import java.util.UUID;

public record AdjustmentWeightUpdateEvent(
        String eventId, Instant timestamp, String joinCode, String hostName, double adjustmentWeight)
        implements RoomScopedEvent {

    public AdjustmentWeightUpdateEvent(String joinCode, String hostName, double adjustmentWeight) {
        this(UUID.randomUUID().toString(), Instant.now(), joinCode, hostName, adjustmentWeight);
    }
}

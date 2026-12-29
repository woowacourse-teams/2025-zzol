package coffeeshout.laddergame.domain.event;

import coffeeshout.global.redis.RoomScopedEvent;
import java.time.Instant;
import java.util.UUID;

public record LadderDrawCommandEvent(
        String eventId, String joinCode, String playerName, int segmentIndex, int row, Instant timestamp)
        implements RoomScopedEvent {

    public static LadderDrawCommandEvent of(String joinCode, String playerName, int segmentIndex, int row) {
        return new LadderDrawCommandEvent(
                UUID.randomUUID().toString(), joinCode, playerName, segmentIndex, row, Instant.now());
    }
}

package coffeeshout.fixture;

import coffeeshout.global.redis.RoomScopedEvent;
import java.time.Instant;
import java.util.UUID;

public record RoomScopedEventDummy(
        String eventId, Instant timestamp, String joinCode, boolean opensRoom, boolean closesRoom)
        implements RoomScopedEvent {

    public static RoomScopedEventDummy 방_이벤트(String joinCode) {
        return new RoomScopedEventDummy(UUID.randomUUID().toString(), Instant.now(), joinCode, false, false);
    }

    public static RoomScopedEventDummy 방을_여는_이벤트(String joinCode) {
        return new RoomScopedEventDummy(UUID.randomUUID().toString(), Instant.now(), joinCode, true, false);
    }

    public static RoomScopedEventDummy 방을_닫는_이벤트(String joinCode) {
        return new RoomScopedEventDummy(UUID.randomUUID().toString(), Instant.now(), joinCode, false, true);
    }
}

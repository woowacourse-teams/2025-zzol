package coffeeshout.global.redis.room;

import java.util.Map;
import java.util.Objects;

record RoomSnapshot(String lastId, Map<String, Object> parts) {

    RoomSnapshot {
        Objects.requireNonNull(lastId, "lastId");
        Objects.requireNonNull(parts, "parts");
    }
}

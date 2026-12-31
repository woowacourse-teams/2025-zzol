package coffeeshout.global.redis.room;

import org.springframework.data.redis.connection.stream.ReadOffset;

public final class RoomEventStream {

    public static final String METRIC_STREAM = "room-events";

    public static final ReadOffset FROM_START = ReadOffset.from("0-0");

    private static final String KEY_PREFIX = "room:";

    private static final String KEY_SUFFIX = ":events";

    private RoomEventStream() {}

    public static String key(String joinCode) {
        return KEY_PREFIX + joinCode + KEY_SUFFIX;
    }
}

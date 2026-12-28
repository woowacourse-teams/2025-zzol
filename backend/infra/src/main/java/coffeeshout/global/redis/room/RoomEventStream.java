package coffeeshout.global.redis.room;

public final class RoomEventStream {

    public static final String METRIC_STREAM = "room-events";

    private static final String KEY_PREFIX = "room:";

    private static final String KEY_SUFFIX = ":events";

    private RoomEventStream() {}

    public static String key(String joinCode) {
        return KEY_PREFIX + joinCode + KEY_SUFFIX;
    }

    public static String joinCodeOf(String key) {
        return key.substring(KEY_PREFIX.length(), key.length() - KEY_SUFFIX.length());
    }
}

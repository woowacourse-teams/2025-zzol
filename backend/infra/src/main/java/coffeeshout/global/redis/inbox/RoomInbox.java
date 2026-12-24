package coffeeshout.global.redis.inbox;

public final class RoomInbox {

    public static final String METRIC_STREAM = "room-inbox";

    private static final String KEY_PREFIX = "room:inbox:";

    private RoomInbox() {}

    public static String key(String joinCode) {
        return KEY_PREFIX + joinCode;
    }

    public static String joinCodeOf(String key) {
        return key.substring(KEY_PREFIX.length());
    }
}

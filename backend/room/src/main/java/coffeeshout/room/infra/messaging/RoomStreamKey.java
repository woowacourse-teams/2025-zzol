package coffeeshout.room.infra.messaging;

import coffeeshout.global.redis.stream.StreamKey;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public enum RoomStreamKey implements StreamKey {
    BROADCAST("room"),
    JOIN("room:join"),
    OUTBOUND("room:outbound");

    private final String redisKey;

    @Override
    public String getRedisKey() {
        return redisKey;
    }
}

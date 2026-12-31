package coffeeshout.fixture;

import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.room.RoomEventStream;
import coffeeshout.global.redis.room.RoomEventSubscriber;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class RoomEventStreamFixture {

    private final RoomOwnership roomOwnership;
    private final RoomEventSubscriber roomEventSubscriber;
    private final StringRedisTemplate stringRedisTemplate;

    public RoomEventStreamFixture(
            RoomOwnership roomOwnership,
            RoomEventSubscriber roomEventSubscriber,
            StringRedisTemplate stringRedisTemplate) {
        this.roomOwnership = roomOwnership;
        this.roomEventSubscriber = roomEventSubscriber;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public void 방을_소유하고_스트림을_연다(String joinCode) {
        roomOwnership.claim(joinCode);
        final String key = RoomEventStream.key(joinCode);
        if (Boolean.FALSE.equals(stringRedisTemplate.hasKey(key))) {
            stringRedisTemplate.opsForStream().createGroup(key, RoomEventStream.FROM_START, "test-fixture");
        }
        roomEventSubscriber.subscribe(joinCode, RoomEventStream.FROM_START);
    }
}

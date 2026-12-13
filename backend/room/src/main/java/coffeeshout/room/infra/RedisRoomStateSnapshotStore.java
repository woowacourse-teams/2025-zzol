package coffeeshout.room.infra;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.exception.custom.SystemException;
import coffeeshout.room.domain.RoomStateSnapshot;
import coffeeshout.room.domain.repository.RoomStateSnapshotStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * 방 스냅샷을 Valkey에 JSON으로 둔다. 방은 삭제될 때 스냅샷도 함께 지우고, TTL은 삭제를 놓쳤을 때의 대비책이다.
 * 방의 최대 수명({@code room.removalDelay})을 TTL로 쓴다.
 */
@Repository
public class RedisRoomStateSnapshotStore implements RoomStateSnapshotStore {

    private static final String KEY_PREFIX = "room:snapshot:";

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration ttl;

    public RedisRoomStateSnapshotStore(
            StringRedisTemplate stringRedisTemplate,
            @Qualifier("redisObjectMapper") ObjectMapper objectMapper,
            @Value("${room.removalDelay}") Duration ttl) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
        this.ttl = ttl;
    }

    @Override
    public void save(RoomStateSnapshot snapshot) {
        try {
            stringRedisTemplate
                    .opsForValue()
                    .set(KEY_PREFIX + snapshot.joinCode(), objectMapper.writeValueAsString(snapshot), ttl);
        } catch (JsonProcessingException e) {
            throw new SystemException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR, "방 스냅샷을 직렬화하지 못했습니다: " + snapshot.joinCode(), e);
        }
    }

    @Override
    public Optional<RoomStateSnapshot> find(JoinCode joinCode) {
        final String json = stringRedisTemplate.opsForValue().get(KEY_PREFIX + joinCode.getValue());
        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, RoomStateSnapshot.class));
        } catch (JsonProcessingException e) {
            throw new SystemException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR, "방 스냅샷을 읽지 못했습니다: " + joinCode.getValue(), e);
        }
    }

    @Override
    public void delete(JoinCode joinCode) {
        stringRedisTemplate.delete(KEY_PREFIX + joinCode.getValue());
    }
}

package coffeeshout.global.redis.room;

import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.exception.custom.SystemException;
import coffeeshout.global.redis.RoomOwnerKey;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class RoomSnapshotStore {

    private static final RedisScript<Long> SAVE_SCRIPT = RedisScript.of("""
            if redis.call('HGET', KEYS[1], ARGV[1]) ~= ARGV[2] then
                return 0
            end
            redis.call('SET', KEYS[2], ARGV[3], 'PX', ARGV[5])
            redis.call('XTRIM', KEYS[3], 'MINID', ARGV[4])
            redis.call('PEXPIRE', KEYS[3], ARGV[5])
            return 1
            """, Long.class);

    private final StringRedisTemplate stringRedisTemplate;
    private final RoomEventProperties properties;

    @Qualifier("redisObjectMapper")
    private final ObjectMapper objectMapper;

    void save(String joinCode, String ownerId, RoomSnapshot snapshot) {
        stringRedisTemplate.execute(
                SAVE_SCRIPT,
                List.of(RoomOwnerKey.VALUE, RoomEventStream.snapshotKey(joinCode), RoomEventStream.key(joinCode)),
                joinCode,
                ownerId,
                serialize(joinCode, snapshot),
                snapshot.lastId(),
                String.valueOf(properties.ttl().toMillis()));
    }

    Optional<RoomSnapshot> find(String joinCode) {
        final String json = stringRedisTemplate.opsForValue().get(RoomEventStream.snapshotKey(joinCode));
        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, RoomSnapshot.class));
        } catch (JsonProcessingException e) {
            log.error("방 스냅샷을 읽을 수 없습니다: joinCode={}", joinCode, e);
            return Optional.empty();
        }
    }

    private String serialize(String joinCode, RoomSnapshot snapshot) {
        try {
            return objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException e) {
            throw new SystemException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "방 스냅샷을 직렬화하지 못했습니다: " + joinCode, e);
        }
    }
}

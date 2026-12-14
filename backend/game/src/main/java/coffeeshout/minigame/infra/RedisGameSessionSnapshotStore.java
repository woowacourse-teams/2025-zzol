package coffeeshout.minigame.infra;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.exception.custom.SystemException;
import coffeeshout.minigame.domain.GameSessionSnapshot;
import coffeeshout.minigame.domain.GameSessionSnapshotStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RedisGameSessionSnapshotStore implements GameSessionSnapshotStore {

    private static final String KEY_PREFIX = "gamesession:snapshot:";

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration ttl;

    public RedisGameSessionSnapshotStore(
            StringRedisTemplate stringRedisTemplate,
            @Qualifier("redisObjectMapper") ObjectMapper objectMapper,
            @Value("${room.removalDelay}") Duration ttl) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
        this.ttl = ttl;
    }

    @Override
    public void save(GameSessionSnapshot snapshot) {
        try {
            stringRedisTemplate
                    .opsForValue()
                    .set(KEY_PREFIX + snapshot.joinCode(), objectMapper.writeValueAsString(snapshot), ttl);
        } catch (JsonProcessingException e) {
            throw new SystemException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR, "게임 세션 스냅샷을 직렬화하지 못했습니다: " + snapshot.joinCode(), e);
        }
    }

    @Override
    public Optional<GameSessionSnapshot> find(JoinCode joinCode) {
        final String json = stringRedisTemplate.opsForValue().get(KEY_PREFIX + joinCode.getValue());
        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, GameSessionSnapshot.class));
        } catch (JsonProcessingException e) {
            throw new SystemException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR, "게임 세션 스냅샷을 읽지 못했습니다: " + joinCode.getValue(), e);
        }
    }

    @Override
    public void delete(JoinCode joinCode) {
        stringRedisTemplate.delete(KEY_PREFIX + joinCode.getValue());
    }
}

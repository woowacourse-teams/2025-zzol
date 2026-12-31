package coffeeshout.global.ownership;

import coffeeshout.global.redis.RoomOwnerKey;
import coffeeshout.global.redis.room.RoomEventStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class RoomOwnership {

    private static final String LEASE_KEY = "rooms:lease";

    private static final String EPOCH_KEY = "rooms:epoch";

    private static final String EPOCH_SEPARATOR = "#";

    // 인스턴스마다 시계가 달라 만료 시각은 Valkey 시계로만 잰다
    private static final String NOW = """
            local time = redis.call('TIME')
            local now = time[1] * 1000 + math.floor(time[2] / 1000)
            """;

    private static final RedisScript<String> CLAIM_SCRIPT = RedisScript.of(NOW + """
            if redis.call('HEXISTS', KEYS[2], ARGV[1]) == 1 then
                return false
            end
            local ownerId = ARGV[2] .. redis.call('INCR', KEYS[3])
            redis.call('HSET', KEYS[2], ARGV[1], ownerId)
            redis.call('ZADD', KEYS[1], now + ARGV[3], ARGV[1])
            redis.call('DEL', KEYS[4])
            return ownerId
            """, String.class);

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> RENEW_SCRIPT = RedisScript.of(NOW + """
            local lost = {}
            for i = 2, #ARGV, 2 do
                if redis.call('HGET', KEYS[2], ARGV[i]) == ARGV[i + 1] then
                    redis.call('ZADD', KEYS[1], now + ARGV[1], ARGV[i])
                else
                    lost[#lost + 1] = ARGV[i]
                end
            end
            return lost
            """, List.class);

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> TAKE_OVER_SCRIPT = RedisScript.of(NOW + """
            local held = {}
            for i = 3, #ARGV do
                held[ARGV[i]] = true
            end
            local taken = {}
            for _, joinCode in ipairs(redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', now)) do
                if not held[joinCode] then
                    local ownerId = ARGV[1] .. redis.call('INCR', KEYS[3])
                    redis.call('HSET', KEYS[2], joinCode, ownerId)
                    redis.call('ZADD', KEYS[1], now + ARGV[2], joinCode)
                    taken[#taken + 1] = joinCode
                    taken[#taken + 1] = ownerId
                end
            end
            return taken
            """, List.class);

    private static final RedisScript<Long> RELEASE_SCRIPT = RedisScript.of("""
            if redis.call('HGET', KEYS[2], ARGV[1]) ~= ARGV[2] then
                return 0
            end
            redis.call('ZREM', KEYS[1], ARGV[1])
            redis.call('HDEL', KEYS[2], ARGV[1])
            redis.call('DEL', KEYS[3])
            return 1
            """, Long.class);

    private final Map<String, String> ownerIds = new ConcurrentHashMap<>();
    private final StringRedisTemplate stringRedisTemplate;
    private final RoomOwnershipProperties properties;
    private final Environment environment;
    private final ApplicationEventPublisher eventPublisher;
    private volatile String ownerIdPrefix;

    public boolean claim(String joinCode) {
        if (isCurrentOwner(joinCode)) {
            return true;
        }
        final String ownerId = stringRedisTemplate.execute(
                CLAIM_SCRIPT,
                List.of(LEASE_KEY, RoomOwnerKey.VALUE, EPOCH_KEY, RoomEventStream.key(joinCode)),
                joinCode,
                ownerIdPrefix(),
                ttlMillis());
        if (ownerId == null) {
            return false;
        }
        ownerIds.put(joinCode, ownerId);
        return true;
    }

    public boolean owns(String joinCode) {
        return ownerIds.containsKey(joinCode);
    }

    public Optional<String> ownerId(String joinCode) {
        return Optional.ofNullable(ownerIds.get(joinCode));
    }

    /**
     * {@link #owns}와 달리 Valkey에 묻는다. 멈췄다 깨어난 인스턴스는 다음 연장까지 잃은 방을 가졌다고 믿으므로,
     * DB 저장이나 방 삭제처럼 되돌릴 수 없는 일 앞에서 쓴다.
     */
    public boolean isCurrentOwner(String joinCode) {
        final String ownerId = ownerIds.get(joinCode);
        return ownerId != null && ownerId.equals(registeredOwnerId(joinCode));
    }

    public boolean hasOwner(String joinCode) {
        return owns(joinCode) || registeredOwnerId(joinCode) != null;
    }

    public Optional<String> ownerUrl(String joinCode) {
        return Optional.ofNullable(registeredOwnerId(joinCode))
                .map(ownerId -> ownerId.substring(0, ownerId.lastIndexOf(EPOCH_SEPARATOR)));
    }

    public void release(String joinCode) {
        final String ownerId = ownerIds.remove(joinCode);
        if (ownerId != null) {
            // 아래 스크립트가 실패해도 이 인스턴스는 이미 방을 내려놓았으므로 먼저 알린다
            eventPublisher.publishEvent(new RoomOwnershipReleasedEvent(joinCode));
            release(joinCode, ownerId);
        }
    }

    @Scheduled(fixedDelayString = "${room-ownership.renew-interval}", scheduler = "roomLeaseScheduler")
    public void renewLeases() {
        final Map<String, String> held = Map.copyOf(ownerIds);
        if (held.isEmpty()) {
            return;
        }
        final List<String> arguments = new ArrayList<>();
        arguments.add(ttlMillis());
        held.forEach((joinCode, ownerId) -> arguments.addAll(List.of(joinCode, ownerId)));
        for (String joinCode : execute(RENEW_SCRIPT, List.of(LEASE_KEY, RoomOwnerKey.VALUE), arguments)) {
            // 그사이 release()가 먼저 지웠으면 정상 종료라 잃은 방이 아니다
            if (ownerIds.remove(joinCode, held.get(joinCode))) {
                log.warn("다른 인스턴스가 이어받은 방을 내려놓습니다: joinCode={}", joinCode);
                eventPublisher.publishEvent(new RoomOwnershipLostEvent(joinCode));
            }
        }
    }

    @Scheduled(fixedDelayString = "${room-ownership.takeover-interval}", scheduler = "roomLeaseScheduler")
    public void takeOverExpiredRooms() {
        takeExpiredRooms().forEach((joinCode, ownerId) -> {
            try {
                log.warn("소유자가 사라진 방을 이어받아 닫습니다: joinCode={}", joinCode);
                release(joinCode, ownerId);
            } catch (RuntimeException e) {
                log.error("이어받은 방을 닫지 못했습니다: joinCode={}", joinCode, e);
            }
        });
    }

    private Map<String, String> takeExpiredRooms() {
        final List<String> arguments = new ArrayList<>(List.of(ownerIdPrefix(), ttlMillis()));
        arguments.addAll(ownerIds.keySet());
        final List<String> taken =
                execute(TAKE_OVER_SCRIPT, List.of(LEASE_KEY, RoomOwnerKey.VALUE, EPOCH_KEY), arguments);
        final Map<String, String> takenOwnerIds = new LinkedHashMap<>();
        for (int i = 0; i < taken.size(); i += 2) {
            takenOwnerIds.put(taken.get(i), taken.get(i + 1));
        }
        return takenOwnerIds;
    }

    private void release(String joinCode, String ownerId) {
        stringRedisTemplate.execute(
                RELEASE_SCRIPT,
                List.of(LEASE_KEY, RoomOwnerKey.VALUE, RoomEventStream.key(joinCode)),
                joinCode,
                ownerId);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private List<String> execute(RedisScript<List> script, List<String> keys, List<String> arguments) {
        return stringRedisTemplate.execute(script, keys, arguments.toArray());
    }

    private String registeredOwnerId(String joinCode) {
        return stringRedisTemplate.<String, String>opsForHash().get(RoomOwnerKey.VALUE, joinCode);
    }

    private String ttlMillis() {
        return String.valueOf(properties.ttl().toMillis());
    }

    private String ownerIdPrefix() {
        if (ownerIdPrefix == null) {
            ownerIdPrefix = advertisedUrl() + EPOCH_SEPARATOR;
        }
        return ownerIdPrefix;
    }

    private String advertisedUrl() {
        final String configured = environment.getProperty("room-ownership.advertised-url");
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        final String port =
                environment.getProperty("local.server.port", environment.getProperty("server.port", "8080"));
        try {
            return "http://" + InetAddress.getLocalHost().getHostAddress() + ":" + port;
        } catch (UnknownHostException e) {
            return "http://localhost:" + port;
        }
    }
}

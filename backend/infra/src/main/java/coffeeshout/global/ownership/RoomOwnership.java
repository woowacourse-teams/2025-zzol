package coffeeshout.global.ownership;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class RoomOwnership {

    private static final String KEY_PREFIX = "room:owner:";

    private static final String EPOCH_KEY_PREFIX = "room:owner-epoch:";

    private static final RedisScript<Long> CLAIM_SCRIPT = RedisScript.of("""
            if redis.call('EXISTS', KEYS[1]) == 1 then
                return 0
            end
            local epoch = redis.call('INCR', KEYS[2])
            redis.call('SET', KEYS[1], ARGV[1] .. ':' .. epoch, 'PX', ARGV[2])
            redis.call('PEXPIRE', KEYS[2], ARGV[3])
            return epoch
            """, Long.class);

    private static final RedisScript<Long> RENEW_SCRIPT = RedisScript.of("""
            local owner = redis.call('GET', KEYS[1])
            if owner == ARGV[1] then
                redis.call('PEXPIRE', KEYS[1], ARGV[2])
                redis.call('PEXPIRE', KEYS[2], ARGV[4])
                return 1
            end
            if not owner and redis.call('GET', KEYS[2]) == ARGV[3] then
                redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
                redis.call('PEXPIRE', KEYS[2], ARGV[4])
                return 1
            end
            return 0
            """, Long.class);

    private static final RedisScript<Long> RELEASE_SCRIPT = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private static final String URL_SEPARATOR = "#";

    private final String instanceNonce = UUID.randomUUID().toString();
    private final Map<String, Long> ownedEpochs = new ConcurrentHashMap<>();
    private final StringRedisTemplate stringRedisTemplate;
    private final RoomOwnershipProperties properties;
    private final Environment environment;
    private volatile String instanceId;

    public RoomOwnership(
            StringRedisTemplate stringRedisTemplate, RoomOwnershipProperties properties, Environment environment) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.properties = properties;
        this.environment = environment;
    }

    public boolean claim(String joinCode) {
        if (ownedEpochs.containsKey(joinCode)) {
            return true;
        }
        final Long epoch = stringRedisTemplate.execute(
                CLAIM_SCRIPT,
                List.of(key(joinCode), epochKey(joinCode)),
                instanceId(),
                String.valueOf(properties.leaseTtl().toMillis()),
                String.valueOf(properties.epochTtl().toMillis()));
        if (epoch == null || epoch == 0) {
            return false;
        }
        ownedEpochs.put(joinCode, epoch);
        return true;
    }

    public boolean owns(String joinCode) {
        return ownedEpochs.containsKey(joinCode);
    }

    public boolean hasLiveOwner(String joinCode) {
        return owns(joinCode) || Boolean.TRUE.equals(stringRedisTemplate.hasKey(key(joinCode)));
    }

    public Optional<String> ownerUrl(String joinCode) {
        final String owner = stringRedisTemplate.opsForValue().get(key(joinCode));
        if (owner == null || !owner.contains(URL_SEPARATOR)) {
            return Optional.empty();
        }
        return Optional.of(owner.substring(0, owner.indexOf(URL_SEPARATOR)));
    }

    public Set<String> ownedJoinCodes() {
        return Set.copyOf(ownedEpochs.keySet());
    }

    public synchronized void release(String joinCode) {
        final Long epoch = ownedEpochs.remove(joinCode);
        if (epoch == null) {
            return;
        }
        stringRedisTemplate.execute(RELEASE_SCRIPT, List.of(key(joinCode)), token(epoch));
    }

    @Scheduled(fixedDelayString = "${room-ownership.renew-interval}", scheduler = "roomOwnershipScheduler")
    public void renewLeases() {
        final String leaseTtlMillis = String.valueOf(properties.leaseTtl().toMillis());
        final String epochTtlMillis = String.valueOf(properties.epochTtl().toMillis());
        for (String joinCode : ownedEpochs.keySet()) {
            renewLease(joinCode, leaseTtlMillis, epochTtlMillis);
        }
    }

    private synchronized void renewLease(String joinCode, String leaseTtlMillis, String epochTtlMillis) {
        final Long epoch = ownedEpochs.get(joinCode);
        if (epoch == null) {
            return;
        }
        try {
            final Long renewed = stringRedisTemplate.execute(
                    RENEW_SCRIPT,
                    List.of(key(joinCode), epochKey(joinCode)),
                    token(epoch),
                    leaseTtlMillis,
                    String.valueOf(epoch),
                    epochTtlMillis);
            if (Long.valueOf(0).equals(renewed)) {
                ownedEpochs.remove(joinCode);
                log.error("다른 인스턴스가 방을 소유했거나 소유 세대가 바뀌어 소유를 내려놓습니다: joinCode={}, epoch={}", joinCode, epoch);
            }
        } catch (Exception e) {
            log.warn("방 소유 임대 연장 실패: joinCode={}", joinCode, e);
        }
    }

    private String token(long epoch) {
        return instanceId() + ":" + epoch;
    }

    private String instanceId() {
        if (instanceId == null) {
            instanceId = advertisedUrl() + URL_SEPARATOR + instanceNonce;
        }
        return instanceId;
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

    private String epochKey(String joinCode) {
        return EPOCH_KEY_PREFIX + joinCode;
    }

    private String key(String joinCode) {
        return KEY_PREFIX + joinCode;
    }
}

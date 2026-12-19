package coffeeshout.global.ownership;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class RoomOwnership {

    private static final String KEY_PREFIX = "room:owner:";
    private static final Duration OWNED_ELSEWHERE_CACHE_TTL = Duration.ofSeconds(1);

    private static final RedisScript<Long> RENEW_SCRIPT = RedisScript.of("""
            local owner = redis.call('GET', KEYS[1])
            if owner == ARGV[1] then
                redis.call('PEXPIRE', KEYS[1], ARGV[2])
                return 1
            end
            if not owner then
                redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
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

    private final String instanceId = System.getenv().getOrDefault("HOSTNAME", "unknown") + ":" + UUID.randomUUID();
    private final Set<String> ownedJoinCodes = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> ownedElsewhereUntil = new ConcurrentHashMap<>();
    private final StringRedisTemplate stringRedisTemplate;
    private final RoomOwnershipProperties properties;
    private final ApplicationEventPublisher eventPublisher;
    private volatile boolean handingOver = false;

    public RoomOwnership(
            StringRedisTemplate stringRedisTemplate,
            RoomOwnershipProperties properties,
            ApplicationEventPublisher eventPublisher) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.properties = properties;
        this.eventPublisher = eventPublisher;
    }

    public boolean claim(String joinCode) {
        if (handingOver) {
            return false;
        }
        if (ownedJoinCodes.contains(joinCode)) {
            return true;
        }
        final Boolean claimed =
                stringRedisTemplate.opsForValue().setIfAbsent(key(joinCode), instanceId, properties.leaseTtl());
        if (!Boolean.TRUE.equals(claimed)) {
            return false;
        }
        ownedJoinCodes.add(joinCode);
        return true;
    }

    public boolean hasLiveOwner(String joinCode) {
        if (ownedJoinCodes.contains(joinCode)) {
            return true;
        }
        final Long until = ownedElsewhereUntil.get(joinCode);
        if (until != null && until > System.nanoTime()) {
            return true;
        }
        if (!Boolean.TRUE.equals(stringRedisTemplate.hasKey(key(joinCode)))) {
            ownedElsewhereUntil.remove(joinCode);
            return false;
        }
        ownedElsewhereUntil.put(joinCode, System.nanoTime() + OWNED_ELSEWHERE_CACHE_TTL.toNanos());
        return true;
    }

    public void forgetOwnedElsewhere(String joinCode) {
        ownedElsewhereUntil.remove(joinCode);
    }

    public void startHandover() {
        this.handingOver = true;
    }

    public boolean isHandingOver() {
        return handingOver;
    }

    public boolean owns(String joinCode) {
        return ownedJoinCodes.contains(joinCode);
    }

    public Set<String> ownedJoinCodes() {
        return Set.copyOf(ownedJoinCodes);
    }

    public synchronized void release(String joinCode) {
        if (!ownedJoinCodes.remove(joinCode)) {
            return;
        }
        stringRedisTemplate.execute(RELEASE_SCRIPT, List.of(key(joinCode)), instanceId);
    }

    @Scheduled(fixedDelayString = "${room-ownership.renew-interval}", scheduler = "roomOwnershipScheduler")
    public void renewLeases() {
        final long now = System.nanoTime();
        ownedElsewhereUntil.values().removeIf(until -> until <= now);
        final String leaseTtlMillis = String.valueOf(properties.leaseTtl().toMillis());
        for (String joinCode : ownedJoinCodes) {
            if (!renewLease(joinCode, leaseTtlMillis)) {
                eventPublisher.publishEvent(new RoomOwnershipLostEvent(joinCode));
            }
        }
    }

    private synchronized boolean renewLease(String joinCode, String leaseTtlMillis) {
        if (!ownedJoinCodes.contains(joinCode)) {
            return true;
        }
        try {
            final Long renewed =
                    stringRedisTemplate.execute(RENEW_SCRIPT, List.of(key(joinCode)), instanceId, leaseTtlMillis);
            if (Long.valueOf(0).equals(renewed)) {
                ownedJoinCodes.remove(joinCode);
                log.error("다른 인스턴스가 방을 소유하고 있어 소유를 내려놓습니다: joinCode={}", joinCode);
                return false;
            }
        } catch (Exception e) {
            log.warn("방 소유 임대 연장 실패: joinCode={}", joinCode, e);
        }
        return true;
    }

    private String key(String joinCode) {
        return KEY_PREFIX + joinCode;
    }
}

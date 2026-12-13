package coffeeshout.global.ownership;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 방을 소유한 인스턴스를 정한다. 방의 상태와 타이머는 소유 인스턴스에만 있고, 그 방의 이벤트도
 * 소유 인스턴스만 처리한다(ADR-0041).
 *
 * <p>소유는 Valkey의 임대로 기록한다. {@code room:owner:{joinCode}}에 인스턴스 ID를 TTL과 함께 두고
 * 주기적으로 연장한다. 소유 인스턴스가 죽으면 연장이 멎어 임대가 만료된다.
 *
 * <p>이벤트마다 Valkey를 조회하지 않도록, 소유 여부는 이 인스턴스가 잡은 방 목록으로 답한다.
 */
@Slf4j
@Component
public class RoomOwnership {

    private static final String KEY_PREFIX = "room:owner:";

    // 내 임대면 연장한다. 임대가 만료돼 없으면 다시 잡는다. 다른 인스턴스의 임대면 0을 돌려준다.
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

    // 내 임대일 때만 지운다. 다른 인스턴스가 이어받은 임대를 지우지 않는다.
    private static final RedisScript<Long> RELEASE_SCRIPT = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    // 프로세스마다 새로 만든다. 방은 프로세스의 메모리에 있으므로, 같은 컨테이너가 다시 떠도 다른 소유자다.
    // 호스트 이름은 Valkey에서 값을 봤을 때 어느 컨테이너인지 알아보려고 붙인다
    private final String instanceId = System.getenv().getOrDefault("HOSTNAME", "unknown") + ":" + UUID.randomUUID();
    private final Set<String> ownedJoinCodes = ConcurrentHashMap.newKeySet();
    private final StringRedisTemplate stringRedisTemplate;
    private final RoomOwnershipProperties properties;

    public RoomOwnership(StringRedisTemplate stringRedisTemplate, RoomOwnershipProperties properties) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.properties = properties;
    }

    /**
     * 방의 소유를 잡는다.
     *
     * @return 이 인스턴스가 소유하게 됐으면 true, 다른 인스턴스가 이미 소유하고 있으면 false
     */
    public boolean claim(String joinCode) {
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

    public boolean owns(String joinCode) {
        return ownedJoinCodes.contains(joinCode);
    }

    // 연장과 겹치지 않게 한다. 연장 스크립트는 임대가 없으면 다시 잡으므로,
    // 연장할 방을 고른 뒤 스크립트를 실행하기 전에 반납이 끼어들면 방금 지운 임대가 되살아난다
    public synchronized void release(String joinCode) {
        if (!ownedJoinCodes.remove(joinCode)) {
            return;
        }
        stringRedisTemplate.execute(RELEASE_SCRIPT, List.of(key(joinCode)), instanceId);
    }

    @Scheduled(fixedDelayString = "${room-ownership.renew-interval}")
    public void renewLeases() {
        final String leaseTtlMillis = String.valueOf(properties.leaseTtl().toMillis());
        for (String joinCode : ownedJoinCodes) {
            renewLease(joinCode, leaseTtlMillis);
        }
    }

    // 방 하나의 연장 실패가 다른 방의 연장을 막지 않게 방마다 격리한다. Valkey에 닿지 못하면 소유를 그대로 둔다.
    // 방으로 들어오는 이벤트가 전부 Valkey를 거치므로, 그동안은 어차피 그 방을 처리하지 못한다.
    private synchronized void renewLease(String joinCode, String leaseTtlMillis) {
        if (!ownedJoinCodes.contains(joinCode)) {
            return;
        }
        try {
            final Long renewed =
                    stringRedisTemplate.execute(RENEW_SCRIPT, List.of(key(joinCode)), instanceId, leaseTtlMillis);
            if (Long.valueOf(0).equals(renewed)) {
                ownedJoinCodes.remove(joinCode);
                log.error("다른 인스턴스가 방을 소유하고 있어 소유를 내려놓습니다: joinCode={}", joinCode);
            }
        } catch (Exception e) {
            log.warn("방 소유 임대 연장 실패: joinCode={}", joinCode, e);
        }
    }

    private String key(String joinCode) {
        return KEY_PREFIX + joinCode;
    }
}

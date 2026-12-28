package coffeeshout.global.ownership;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
public class RoomOwnership {

    private static final String KEY_PREFIX = "room:owner:";

    private static final RedisScript<Long> RELEASE_SCRIPT = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private static final String URL_SEPARATOR = "#";

    private final String instanceNonce = UUID.randomUUID().toString();
    private final Set<String> ownedJoinCodes = ConcurrentHashMap.newKeySet();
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
        if (owns(joinCode)) {
            return true;
        }
        final Boolean claimed =
                stringRedisTemplate.opsForValue().setIfAbsent(key(joinCode), instanceId(), properties.ttl());
        if (!Boolean.TRUE.equals(claimed)) {
            return false;
        }
        ownedJoinCodes.add(joinCode);
        return true;
    }

    public boolean owns(String joinCode) {
        return ownedJoinCodes.contains(joinCode);
    }

    public boolean hasOwner(String joinCode) {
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
        return Set.copyOf(ownedJoinCodes);
    }

    public void release(String joinCode) {
        if (ownedJoinCodes.remove(joinCode)) {
            stringRedisTemplate.execute(RELEASE_SCRIPT, List.of(key(joinCode)), instanceId());
        }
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

    private String key(String joinCode) {
        return KEY_PREFIX + joinCode;
    }
}

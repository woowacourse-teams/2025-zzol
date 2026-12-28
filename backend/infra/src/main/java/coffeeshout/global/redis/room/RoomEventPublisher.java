package coffeeshout.global.redis.room;

import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
@RequiredArgsConstructor
public class RoomEventPublisher {

    private static final RedisScript<String> APPEND_SCRIPT = RedisScript.of("""
            local id = redis.call('XADD', KEYS[1], 'MAXLEN', '~', ARGV[1], '*', unpack(ARGV, 3))
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return id
            """, String.class);

    private final StringRedisTemplate stringRedisTemplate;
    private final ReactiveStringRedisTemplate reactiveStringRedisTemplate;
    private final RoomEventProperties properties;

    @PostConstruct
    void loadScript() {
        stringRedisTemplate.execute((RedisCallback<String>) connection -> connection
                .scriptingCommands()
                .scriptLoad(APPEND_SCRIPT.getScriptAsString().getBytes(StandardCharsets.UTF_8)));
    }

    public void publish(String joinCode, Map<String, String> fields) {
        stringRedisTemplate.execute(
                APPEND_SCRIPT, List.of(RoomEventStream.key(joinCode)), (Object[]) arguments(fields));
    }

    public Mono<Void> publishAsync(String joinCode, Map<String, String> fields) {
        return reactiveStringRedisTemplate
                .execute(APPEND_SCRIPT, List.of(RoomEventStream.key(joinCode)), Arrays.asList(arguments(fields)))
                .then();
    }

    private String[] arguments(Map<String, String> fields) {
        final List<String> arguments = new ArrayList<>(2 + fields.size() * 2);
        arguments.add(String.valueOf(properties.maxLength()));
        arguments.add(String.valueOf(properties.ttl().toMillis()));
        fields.forEach((field, value) -> {
            arguments.add(field);
            arguments.add(value);
        });
        return arguments.toArray(String[]::new);
    }
}

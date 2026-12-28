package coffeeshout.global.redis.room;

import coffeeshout.global.redis.RoomScopedEvent;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.connection.RedisStreamCommands.TrimOptions;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
@RequiredArgsConstructor
public class RoomEventPublisher {

    private final StringRedisTemplate stringRedisTemplate;
    private final ReactiveStringRedisTemplate reactiveStringRedisTemplate;
    private final RoomEventProperties properties;

    public void publish(RoomScopedEvent event, Map<String, String> fields) {
        stringRedisTemplate.opsForStream().add(record(event, fields), options(event));
        if (event.opensRoom()) {
            stringRedisTemplate.expire(RoomEventStream.key(event.joinCode()), properties.ttl());
        }
    }

    public Mono<Void> publishAsync(RoomScopedEvent event, Map<String, String> fields) {
        final Mono<Void> added = reactiveStringRedisTemplate
                .opsForStream()
                .add(record(event, fields), options(event))
                .then();
        if (event.opensRoom()) {
            return added.then(
                            reactiveStringRedisTemplate.expire(RoomEventStream.key(event.joinCode()), properties.ttl()))
                    .then();
        }
        return added;
    }

    private MapRecord<String, String, String> record(RoomScopedEvent event, Map<String, String> fields) {
        return StreamRecords.newRecord()
                .in(RoomEventStream.key(event.joinCode()))
                .ofMap(fields);
    }

    private XAddOptions options(RoomScopedEvent event) {
        return XAddOptions.trim(TrimOptions.maxLen(properties.maxLength()).approximate())
                .nomkstream(!event.opensRoom());
    }
}

package coffeeshout.global.redis.room;

import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.ownership.RoomOwnershipLostEvent;
import coffeeshout.global.ownership.RoomOwnershipReleasedEvent;
import coffeeshout.global.redis.stream.StreamRecordHandler;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.LockSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamReadRequest;
import org.springframework.data.redis.stream.Subscription;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class RoomEventSubscriber {

    private static final Duration ERROR_PAUSE = Duration.ofMillis(500);

    private final StreamMessageListenerContainer<String, MapRecord<String, String, String>> roomEventContainer;
    private final StreamRecordHandler recordHandler;
    private final RoomOwnership roomOwnership;
    private final Map<String, Subscription> subscriptions = new ConcurrentHashMap<>();

    @PostConstruct
    void prepareCounter() {
        recordHandler.prepareCounter(RoomEventStream.METRIC_STREAM);
    }

    public void subscribe(String joinCode, ReadOffset offset) {
        subscriptions.computeIfAbsent(joinCode, key -> roomOwnership.owns(key) ? register(key, offset) : null);
    }

    @EventListener
    public void unsubscribe(RoomOwnershipLostEvent event) {
        unsubscribe(event.joinCode());
    }

    @EventListener
    public void unsubscribe(RoomOwnershipReleasedEvent event) {
        unsubscribe(event.joinCode());
    }

    private Subscription register(String joinCode, ReadOffset offset) {
        return roomEventContainer.register(
                StreamReadRequest.builder(StreamOffset.create(RoomEventStream.key(joinCode), offset))
                        .cancelOnError(e -> false)
                        .errorHandler(e -> pauseAfterError(joinCode, e))
                        .build(),
                message -> handle(joinCode, message));
    }

    private void handle(String joinCode, MapRecord<String, String, String> message) {
        try {
            recordHandler.handle(RoomEventStream.METRIC_STREAM, message);
        } catch (Error e) {
            log.error("방 이벤트를 처리하지 못했습니다: joinCode={}, recordId={}", joinCode, message.getId(), e);
        }
    }

    private void unsubscribe(String joinCode) {
        final Subscription subscription = subscriptions.remove(joinCode);
        if (subscription != null) {
            roomEventContainer.remove(subscription);
        }
    }

    private void pauseAfterError(String joinCode, Throwable error) {
        if (!roomEventContainer.isRunning()) {
            return;
        }
        log.error("방 이벤트 스트림을 읽지 못했습니다: joinCode={}", joinCode, error);
        LockSupport.parkNanos(ERROR_PAUSE.toNanos());
    }
}

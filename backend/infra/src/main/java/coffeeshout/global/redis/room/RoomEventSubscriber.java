package coffeeshout.global.redis.room;

import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.ownership.RoomOwnershipLostEvent;
import coffeeshout.global.ownership.RoomOwnershipReleasedEvent;
import coffeeshout.global.redis.stream.StreamRecordHandler;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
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
    private final Map<String, RoomSubscription> subscriptions = new ConcurrentHashMap<>();

    @PostConstruct
    void prepareCounter() {
        recordHandler.prepareCounter(RoomEventStream.METRIC_STREAM);
    }

    public void subscribe(String joinCode, ReadOffset offset) {
        subscriptions.computeIfAbsent(
                joinCode,
                key -> roomOwnership
                        .ownerId(key)
                        .map(ownerId -> register(key, ownerId, offset))
                        .orElse(null));
    }

    Set<String> subscribedJoinCodes() {
        return Set.copyOf(subscriptions.keySet());
    }

    <T> Optional<T> readBetweenEvents(String joinCode, Function<RoomEventPosition, Optional<T>> reader) {
        return Optional.ofNullable(subscriptions.get(joinCode))
                .flatMap(subscribed -> subscribed.progress().readBetweenEvents(reader));
    }

    @EventListener
    public void unsubscribe(RoomOwnershipLostEvent event) {
        unsubscribe(event.joinCode());
    }

    @EventListener
    public void unsubscribe(RoomOwnershipReleasedEvent event) {
        unsubscribe(event.joinCode());
    }

    private RoomSubscription register(String joinCode, String ownerId, ReadOffset offset) {
        final RoomEventProgress progress = new RoomEventProgress(ownerId, offset.getOffset());
        final Subscription subscription = roomEventContainer.register(
                StreamReadRequest.builder(StreamOffset.create(RoomEventStream.key(joinCode), offset))
                        .cancelOnError(e -> false)
                        .errorHandler(e -> pauseAfterError(joinCode, e))
                        .build(),
                message -> progress.handle(message.getId().getValue(), () -> handle(joinCode, message)));
        return new RoomSubscription(progress, subscription);
    }

    private void handle(String joinCode, MapRecord<String, String, String> message) {
        try {
            recordHandler.handle(RoomEventStream.METRIC_STREAM, message);
        } catch (Error e) {
            log.error("방 이벤트를 처리하지 못했습니다: joinCode={}, recordId={}", joinCode, message.getId(), e);
        }
    }

    private void unsubscribe(String joinCode) {
        final RoomSubscription subscribed = subscriptions.remove(joinCode);
        if (subscribed != null) {
            subscribed.progress().close();
            roomEventContainer.remove(subscribed.subscription());
        }
    }

    private void pauseAfterError(String joinCode, Throwable error) {
        if (!roomEventContainer.isRunning()) {
            return;
        }
        log.error("방 이벤트 스트림을 읽지 못했습니다: joinCode={}", joinCode, error);
        LockSupport.parkNanos(ERROR_PAUSE.toNanos());
    }

    private record RoomSubscription(RoomEventProgress progress, Subscription subscription) {}
}

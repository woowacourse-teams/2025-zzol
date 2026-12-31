package coffeeshout.global.redis.config;

import coffeeshout.fixture.BaseEventDummy;
import coffeeshout.fixture.RoomScopedEventDummy;
import coffeeshout.fixture.RoomSnapshotPartFake;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class RedisStreamResilienceTestConfig {

    public static final String THROW_PREFIX = "THROW:";

    @Bean
    public RecordingDummyEventConsumer recordingDummyEventConsumer() {
        return new RecordingDummyEventConsumer();
    }

    @Bean
    public RecordingRoomEventConsumer recordingRoomEventConsumer() {
        return new RecordingRoomEventConsumer();
    }

    @Bean
    public RoomSnapshotPartFake roomSnapshotPartFake(RecordingRoomEventConsumer recordingRoomEventConsumer) {
        return new RoomSnapshotPartFake(recordingRoomEventConsumer::eventIdsOf);
    }

    public static class RecordingRoomEventConsumer implements Consumer<RoomScopedEventDummy> {

        private final List<RoomScopedEventDummy> events = new CopyOnWriteArrayList<>();
        private final Map<String, CountDownLatch> gates = new ConcurrentHashMap<>();

        @Override
        public void accept(RoomScopedEventDummy event) {
            final CountDownLatch gate = gates.get(event.joinCode());
            if (gate != null) {
                awaitOpen(gate);
            }
            events.add(event);
        }

        public CountDownLatch blockRoom(String joinCode) {
            return gates.computeIfAbsent(joinCode, key -> new CountDownLatch(1));
        }

        private void awaitOpen(CountDownLatch gate) {
            try {
                gate.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        public List<String> eventIdsOf(String joinCode) {
            return events.stream()
                    .filter(event -> event.joinCode().equals(joinCode))
                    .map(RoomScopedEventDummy::eventId)
                    .toList();
        }
    }

    public static class RecordingDummyEventConsumer implements Consumer<BaseEventDummy> {

        private final List<String> payloads = new CopyOnWriteArrayList<>();

        @Override
        public void accept(BaseEventDummy event) {
            if (event.payload().startsWith(THROW_PREFIX)) {
                throw new RuntimeException("의도된 Consumer 실패: " + event.payload());
            }
            payloads.add(event.payload());
        }

        public List<String> payloads() {
            return List.copyOf(payloads);
        }
    }
}

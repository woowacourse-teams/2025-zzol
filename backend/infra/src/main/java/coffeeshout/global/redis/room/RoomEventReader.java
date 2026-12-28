package coffeeshout.global.redis.room;

import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.stream.StreamRecordHandler;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.LockSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class RoomEventReader implements SmartLifecycle {

    private static final ReadOffset FIRST = ReadOffset.from("0-0");

    private final StringRedisTemplate stringRedisTemplate;
    private final RoomOwnership roomOwnership;
    private final StreamRecordHandler recordHandler;
    private final RoomEventProperties properties;
    private final Map<String, ReadOffset> offsets = new HashMap<>();
    private volatile boolean running;
    private ExecutorService reader;
    private RoomEventWorkers workers;

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        recordHandler.prepareCounter(RoomEventStream.METRIC_STREAM);
        workers = new RoomEventWorkers(properties.workers(), properties.workerQueueCapacity());
        reader = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("room-events-reader").daemon(true).factory());
        running = true;
        reader.execute(this::readUntilStopped);
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        reader.close();
        workers.shutdown();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return 1024;
    }

    private void readUntilStopped() {
        while (running) {
            try {
                trackOwnedRooms();
                if (offsets.isEmpty()) {
                    pause();
                    continue;
                }
                read().forEach(this::submit);
            } catch (Exception e) {
                log.error("방 이벤트 스트림을 읽지 못했습니다.", e);
                pause();
            }
        }
    }

    private void trackOwnedRooms() {
        final Set<String> owned = roomOwnership.ownedJoinCodes();
        offsets.keySet().retainAll(owned);
        owned.forEach(joinCode -> offsets.putIfAbsent(joinCode, FIRST));
    }

    @SuppressWarnings("unchecked")
    private List<MapRecord<String, String, String>> read() {
        final StreamOffset<String>[] streams = offsets.entrySet().stream()
                .map(entry -> StreamOffset.create(RoomEventStream.key(entry.getKey()), entry.getValue()))
                .toArray(StreamOffset[]::new);
        final List<MapRecord<String, String, String>> records = stringRedisTemplate
                .<String, String>opsForStream()
                .read(
                        StreamReadOptions.empty()
                                .block(properties.blockTimeout())
                                .count(properties.batchSize()),
                        streams);
        return records == null ? List.of() : records;
    }

    private void submit(MapRecord<String, String, String> message) {
        final String joinCode = RoomEventStream.joinCodeOf(message.getStream());
        offsets.put(joinCode, ReadOffset.from(message.getId()));
        workers.execute(joinCode, () -> recordHandler.handle(RoomEventStream.METRIC_STREAM, message));
    }

    private void pause() {
        LockSupport.parkNanos(properties.blockTimeout().toNanos());
    }
}

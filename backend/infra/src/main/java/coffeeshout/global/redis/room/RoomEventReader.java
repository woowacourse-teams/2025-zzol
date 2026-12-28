package coffeeshout.global.redis.room;

import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.BaseEvent;
import coffeeshout.global.redis.EventDispatcher;
import coffeeshout.global.redis.EventTypeName;
import coffeeshout.global.redis.stream.StreamRecordFields;
import coffeeshout.global.redis.stream.StreamTracePropagator;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class RoomEventReader implements SmartLifecycle {

    private static final ReadOffset FIRST = ReadOffset.from("0-0");

    private final StringRedisTemplate stringRedisTemplate;
    private final RoomOwnership roomOwnership;
    private final EventDispatcher eventDispatcher;
    private final StreamTracePropagator streamTracePropagator;
    private final ObjectMapper redisObjectMapper;
    private final RoomEventProperties properties;
    private final StreamReadOptions readOptions;
    private final Counter consumed;
    private final Map<String, ReadOffset> offsets = new HashMap<>();
    private volatile boolean running;
    private Thread reader;
    private List<ExecutorService> workers = List.of();

    public RoomEventReader(
            StringRedisTemplate stringRedisTemplate,
            RoomOwnership roomOwnership,
            EventDispatcher eventDispatcher,
            StreamTracePropagator streamTracePropagator,
            @Qualifier("redisObjectMapper") ObjectMapper redisObjectMapper,
            RoomEventProperties properties,
            MeterRegistry meterRegistry) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.roomOwnership = roomOwnership;
        this.eventDispatcher = eventDispatcher;
        this.streamTracePropagator = streamTracePropagator;
        this.redisObjectMapper = redisObjectMapper;
        this.properties = properties;
        this.readOptions =
                StreamReadOptions.empty().block(properties.blockTimeout()).count(properties.batchSize());
        this.consumed = Counter.builder("redis.stream.consumed")
                .description("Redis Stream에서 소비한 메시지 수")
                .tag("stream", RoomEventStream.METRIC_STREAM)
                .register(meterRegistry);
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        workers = IntStream.range(0, properties.workers())
                .mapToObj(this::newWorker)
                .toList();
        running = true;
        reader = Thread.ofPlatform().name("room-events-reader").daemon(true).start(this::readLoop);
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        try {
            reader.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        workers.forEach(ExecutorService::shutdown);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return 1024;
    }

    private ExecutorService newWorker(int index) {
        return new ThreadPoolExecutor(
                1,
                1,
                0,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(properties.workerQueueCapacity()),
                Thread.ofPlatform()
                        .name("room-events-worker-" + index)
                        .daemon(true)
                        .factory(),
                RoomEventReader::waitForSpace);
    }

    private static void waitForSpace(Runnable task, ThreadPoolExecutor worker) {
        try {
            worker.getQueue().put(task);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void readLoop() {
        while (running) {
            try {
                readOnce();
            } catch (Exception e) {
                if (running) {
                    log.error("방 이벤트 스트림을 읽지 못했습니다.", e);
                    pause();
                }
            }
        }
    }

    private void readOnce() {
        final Set<String> owned = roomOwnership.ownedJoinCodes();
        offsets.keySet().retainAll(owned);
        owned.forEach(joinCode -> offsets.putIfAbsent(joinCode, FIRST));
        if (offsets.isEmpty()) {
            pause();
            return;
        }
        final List<MapRecord<String, String, String>> records =
                stringRedisTemplate.<String, String>opsForStream().read(readOptions, streamOffsets());
        if (records == null) {
            return;
        }
        for (MapRecord<String, String, String> message : records) {
            final String joinCode = RoomEventStream.joinCodeOf(message.getStream());
            offsets.put(joinCode, ReadOffset.from(message.getId()));
            workerFor(joinCode).execute(() -> handle(message));
        }
    }

    @SuppressWarnings("unchecked")
    private StreamOffset<String>[] streamOffsets() {
        return offsets.entrySet().stream()
                .map(entry -> StreamOffset.create(RoomEventStream.key(entry.getKey()), entry.getValue()))
                .toArray(StreamOffset[]::new);
    }

    private ExecutorService workerFor(String joinCode) {
        return workers.get(Math.floorMod(joinCode.hashCode(), workers.size()));
    }

    private void handle(MapRecord<String, String, String> message) {
        consumed.increment();
        final Map<String, String> fields = message.getValue();
        final String payload = fields.get(StreamRecordFields.PAYLOAD);
        if (payload == null) {
            log.error("payload 필드가 없는 레코드입니다: stream={}, recordId={}", message.getStream(), message.getId());
            return;
        }
        try {
            final BaseEvent event = redisObjectMapper.readValue(payload, BaseEvent.class);
            streamTracePropagator.runInConsumerScope(
                    fields,
                    EventTypeName.of(event),
                    () -> eventDispatcher.handle(RoomEventStream.METRIC_STREAM, event));
        } catch (Exception e) {
            log.error("방 이벤트를 처리하지 못했습니다: stream={}, recordId={}", message.getStream(), message.getId(), e);
        }
    }

    private void pause() {
        try {
            TimeUnit.MILLISECONDS.sleep(properties.blockTimeout().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

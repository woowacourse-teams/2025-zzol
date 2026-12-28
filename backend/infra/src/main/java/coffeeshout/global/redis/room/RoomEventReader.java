package coffeeshout.global.redis.room;

import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.BaseEvent;
import coffeeshout.global.redis.EventDispatcher;
import coffeeshout.global.redis.EventTypeName;
import coffeeshout.global.redis.stream.StreamRecordFields;
import coffeeshout.global.redis.stream.StreamTracePropagator;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.lettuce.core.RedisClient;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.XReadArgs.StreamOffset;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class RoomEventReader implements SmartLifecycle {

    private static final String FIRST_ID = "0-0";

    private final LettuceConnectionFactory connectionFactory;
    private final RoomOwnership roomOwnership;
    private final EventDispatcher eventDispatcher;
    private final StreamTracePropagator streamTracePropagator;
    private final ObjectMapper redisObjectMapper;
    private final RoomEventProperties properties;
    private final Counter consumed;
    private final Map<String, String> lastIds = new HashMap<>();
    private volatile boolean running;
    private Thread reader;
    private List<Worker> workers = List.of();
    private StatefulRedisConnection<String, String> connection;

    public RoomEventReader(
            LettuceConnectionFactory connectionFactory,
            RoomOwnership roomOwnership,
            EventDispatcher eventDispatcher,
            StreamTracePropagator streamTracePropagator,
            @Qualifier("redisObjectMapper") ObjectMapper redisObjectMapper,
            RoomEventProperties properties,
            MeterRegistry meterRegistry) {
        this.connectionFactory = connectionFactory;
        this.roomOwnership = roomOwnership;
        this.eventDispatcher = eventDispatcher;
        this.streamTracePropagator = streamTracePropagator;
        this.redisObjectMapper = redisObjectMapper;
        this.properties = properties;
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
        connection = ((RedisClient) connectionFactory.getRequiredNativeClient()).connect();
        final List<Worker> started = new ArrayList<>();
        for (int index = 0; index < properties.workers(); index++) {
            final Worker worker = new Worker(properties.workerQueueCapacity());
            Thread.ofPlatform().name("room-events-worker-" + index).daemon(true).start(worker);
            started.add(worker);
        }
        workers = List.copyOf(started);
        running = true;
        reader = Thread.ofPlatform().name("room-events-reader").daemon(true).start(this::readLoop);
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        joinQuietly(reader);
        workers.forEach(Worker::stop);
        connection.close();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return 1024;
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
        lastIds.keySet().retainAll(owned);
        owned.forEach(joinCode -> lastIds.putIfAbsent(joinCode, FIRST_ID));
        if (lastIds.isEmpty()) {
            pause();
            return;
        }
        final List<StreamMessage<String, String>> messages = connection
                .sync()
                .xread(
                        XReadArgs.Builder.block(properties.blockTimeout().toMillis())
                                .count(properties.batchSize()),
                        offsets());
        if (messages == null) {
            return;
        }
        for (StreamMessage<String, String> message : messages) {
            final String joinCode = RoomEventStream.joinCodeOf(message.getStream());
            if (!lastIds.containsKey(joinCode)) {
                continue;
            }
            lastIds.put(joinCode, message.getId());
            workerFor(joinCode).submit(() -> handle(message));
        }
    }

    private StreamOffset<String>[] offsets() {
        @SuppressWarnings("unchecked")
        final StreamOffset<String>[] offsets = new StreamOffset[lastIds.size()];
        int index = 0;
        for (Map.Entry<String, String> entry : lastIds.entrySet()) {
            offsets[index++] = StreamOffset.from(RoomEventStream.key(entry.getKey()), entry.getValue());
        }
        return offsets;
    }

    private Worker workerFor(String joinCode) {
        return workers.get(Math.floorMod(joinCode.hashCode(), workers.size()));
    }

    private void handle(StreamMessage<String, String> message) {
        consumed.increment();
        final Map<String, String> fields = new HashMap<>(message.getBody());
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
            log.error("방 이벤트 스트림 메시지를 처리하지 못했습니다: stream={}, recordId={}", message.getStream(), message.getId(), e);
        }
    }

    private void pause() {
        try {
            TimeUnit.MILLISECONDS.sleep(properties.blockTimeout().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void joinQuietly(Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class Worker implements Runnable {

        private final BlockingQueue<Runnable> tasks;
        private volatile boolean stopped;

        private Worker(int capacity) {
            this.tasks = new LinkedBlockingQueue<>(capacity);
        }

        private void submit(Runnable task) {
            try {
                tasks.put(task);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void stop() {
            stopped = true;
        }

        @Override
        public void run() {
            while (!stopped || !tasks.isEmpty()) {
                try {
                    final Runnable task = tasks.poll(100, TimeUnit.MILLISECONDS);
                    if (task != null) {
                        task.run();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}

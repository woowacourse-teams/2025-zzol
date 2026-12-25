package coffeeshout.room.infra.messaging.outbound;

import coffeeshout.global.redis.BaseEvent;
import coffeeshout.websocket.LoggingSimpMessagingTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.lettuce.core.RedisClient;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class TransientOutboundSubscriber implements SmartLifecycle {

    static final String CHANNEL = "room:outbound:transient";

    private final LettuceConnectionFactory connectionFactory;
    private final LoggingSimpMessagingTemplate messagingTemplate;
    private final ObjectMapper redisObjectMapper;
    private volatile boolean running;
    private StatefulRedisPubSubConnection<String, String> connection;
    private ExecutorService deliverer;

    public TransientOutboundSubscriber(
            LettuceConnectionFactory connectionFactory,
            LoggingSimpMessagingTemplate messagingTemplate,
            @Qualifier("redisObjectMapper") ObjectMapper redisObjectMapper) {
        this.connectionFactory = connectionFactory;
        this.messagingTemplate = messagingTemplate;
        this.redisObjectMapper = redisObjectMapper;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        deliverer = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("ws-transient-outbound").daemon(true).factory());
        connection = ((RedisClient) connectionFactory.getRequiredNativeClient()).connectPubSub();
        connection.addListener(new RedisPubSubAdapter<>() {
            @Override
            public void message(String channel, String message) {
                deliverer.execute(() -> deliver(message));
            }
        });
        connection.sync().subscribe(CHANNEL);
        running = true;
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        connection.close();
        deliverer.shutdown();
        try {
            deliverer.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return 1024;
    }

    private void deliver(String message) {
        try {
            final BaseEvent event = redisObjectMapper.readValue(message, BaseEvent.class);
            if (event instanceof WebSocketOutboundEvent outbound) {
                messagingTemplate.deliverLocally(outbound.toMessage());
            }
        } catch (Exception e) {
            log.warn("일시 메시지를 전달하지 못했습니다.", e);
        }
    }
}

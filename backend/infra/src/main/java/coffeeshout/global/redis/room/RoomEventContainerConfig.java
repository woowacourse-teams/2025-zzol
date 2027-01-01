package coffeeshout.global.redis.room;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamMessageListenerContainerOptions;

@Configuration
public class RoomEventContainerConfig {

    private static final int PHASE = 1024;

    @Bean
    public StreamMessageListenerContainer<String, MapRecord<String, String, String>> roomEventContainer(
            RedisConnectionFactory connectionFactory, RoomEventProperties properties) {
        return StreamMessageListenerContainer.create(
                connectionFactory,
                StreamMessageListenerContainerOptions.builder()
                        .batchSize(properties.batchSize())
                        .pollTimeout(properties.blockTimeout())
                        .executor(new SimpleAsyncTaskExecutor("room-events-"))
                        .phase(PHASE)
                        .build());
    }
}

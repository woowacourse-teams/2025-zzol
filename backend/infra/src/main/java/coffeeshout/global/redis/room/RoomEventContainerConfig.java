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

    // 웹 드레인이 끝난 뒤, 커넥션 팩토리(phase 0)보다 먼저 멈춘다 (docs/architecture.md "종료 순서")
    private static final int PHASE = 1024;

    @Bean
    public StreamMessageListenerContainer<String, MapRecord<String, String, String>> roomEventContainer(
            RedisConnectionFactory connectionFactory, RoomEventProperties properties) {
        return StreamMessageListenerContainer.create(
                connectionFactory,
                StreamMessageListenerContainerOptions.builder()
                        .batchSize(properties.batchSize())
                        .pollTimeout(properties.blockTimeout())
                        // 구독마다 스레드 하나를 계속 쥔다. JDK 21의 가상 스레드는 synchronized 안에서 Redis를 기다리는
                        // Consumer(눈치게임)가 캐리어를 붙잡아 다른 방까지 멈추므로 쓰지 않는다
                        .executor(new SimpleAsyncTaskExecutor("room-events-"))
                        .phase(PHASE)
                        .build());
    }
}

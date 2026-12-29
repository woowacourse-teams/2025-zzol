package coffeeshout.room.infra.messaging.outbound;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class TransientOutboundConfig {

    private static final int LISTENER_PHASE = 1024;

    @Bean(defaultCandidate = false)
    public ThreadPoolTaskExecutor transientOutboundExecutor() {
        final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setThreadNamePrefix("ws-transient-outbound-");
        return executor;
    }

    @Bean(defaultCandidate = false)
    public RedisMessageListenerContainer transientOutboundContainer(
            RedisConnectionFactory connectionFactory,
            @Qualifier("transientOutboundExecutor") ThreadPoolTaskExecutor executor,
            TransientOutboundSubscriber subscriber) {
        final RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.setTaskExecutor(executor);
        container.setPhase(LISTENER_PHASE);
        container.addMessageListener(subscriber, ChannelTopic.of(TransientOutboundSubscriber.CHANNEL));
        return container;
    }
}

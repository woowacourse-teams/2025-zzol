package coffeeshout.global.redis.inbox;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "redis.room-inbox")
public record RoomInboxProperties(
        @Positive int maxLength,
        @Positive int batchSize,
        @NotNull Duration blockTimeout,
        @NotNull Duration ttl,
        @Positive int workers,
        @Positive int workerQueueCapacity) {}

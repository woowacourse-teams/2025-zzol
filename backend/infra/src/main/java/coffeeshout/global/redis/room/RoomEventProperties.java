package coffeeshout.global.redis.room;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "redis.room-events")
public record RoomEventProperties(
        @Positive int maxLength,
        @Positive int batchSize,
        @NotNull Duration blockTimeout,
        @NotNull Duration ttl,
        @Positive int workers,
        @Positive int workerQueueCapacity) {}

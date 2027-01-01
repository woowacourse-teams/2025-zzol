package coffeeshout.minigame.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "member-record.cache")
public record MemberRecordCacheProperties(
        @NotNull @DurationMin(nanos = 1) Duration refreshAfterWrite,
        @NotNull @DurationMin(nanos = 1) Duration expireAfterWrite) {}

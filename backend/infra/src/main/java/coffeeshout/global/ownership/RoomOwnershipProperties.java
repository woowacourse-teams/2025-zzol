package coffeeshout.global.ownership;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "room-ownership")
public record RoomOwnershipProperties(@NotNull Duration ttl) {}

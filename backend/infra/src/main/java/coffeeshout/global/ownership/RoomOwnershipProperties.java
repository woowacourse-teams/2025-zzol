package coffeeshout.global.ownership;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "room-ownership")
public record RoomOwnershipProperties(
        @NotNull Duration leaseTtl,
        @NotNull Duration renewInterval,
        @NotNull Duration epochTtl) {

    public RoomOwnershipProperties {
        if (leaseTtl != null && renewInterval != null && renewInterval.compareTo(leaseTtl) >= 0) {
            throw new IllegalArgumentException("room-ownership.renew-interval은 lease-ttl보다 짧아야 합니다: renew-interval="
                    + renewInterval + ", lease-ttl=" + leaseTtl);
        }
        if (leaseTtl != null && epochTtl != null && epochTtl.compareTo(leaseTtl) <= 0) {
            throw new IllegalArgumentException(
                    "room-ownership.epoch-ttl은 lease-ttl보다 길어야 합니다: epoch-ttl=" + epochTtl + ", lease-ttl=" + leaseTtl);
        }
    }
}

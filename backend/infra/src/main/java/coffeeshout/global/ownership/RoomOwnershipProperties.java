package coffeeshout.global.ownership;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 방 소유 임대 설정.
 *
 * @param leaseTtl      임대 만료 시간. 소유 인스턴스가 죽으면 이 시간이 지나 임대가 사라진다
 * @param renewInterval 임대 연장 주기. 연장이 한두 번 실패해도 임대가 유지되도록 leaseTtl보다 충분히 짧게 둔다
 */
@Validated
@ConfigurationProperties(prefix = "room-ownership")
public record RoomOwnershipProperties(
        @NotNull Duration leaseTtl, @NotNull Duration renewInterval) {

    // 연장 주기는 @Scheduled가 프로퍼티를 직접 읽는다. 여기서는 임대가 연장보다 먼저 만료되는 설정을 기동할 때 막는다
    public RoomOwnershipProperties {
        if (leaseTtl != null && renewInterval != null && renewInterval.compareTo(leaseTtl) >= 0) {
            throw new IllegalArgumentException("room-ownership.renew-interval은 lease-ttl보다 짧아야 합니다: renew-interval="
                    + renewInterval + ", lease-ttl=" + leaseTtl);
        }
    }
}

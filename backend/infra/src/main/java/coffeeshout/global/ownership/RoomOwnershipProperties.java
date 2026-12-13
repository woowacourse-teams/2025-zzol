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
        @NotNull Duration leaseTtl, @NotNull Duration renewInterval) {}

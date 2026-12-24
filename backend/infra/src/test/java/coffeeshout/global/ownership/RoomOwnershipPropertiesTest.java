package coffeeshout.global.ownership;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RoomOwnershipPropertiesTest {

    @Test
    void 연장_주기가_임대_만료_시간보다_짧으면_만들어진다() {
        assertThatCode(() -> new RoomOwnershipProperties(
                        Duration.ofSeconds(30), Duration.ofSeconds(10), Duration.ofHours(1)))
                .doesNotThrowAnyException();
    }

    @Test
    void 연장_주기가_임대_만료_시간_이상이면_만들_수_없다() {
        assertThatThrownBy(() -> new RoomOwnershipProperties(
                        Duration.ofSeconds(30), Duration.ofSeconds(30), Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 소유_세대_보관_시간이_임대_만료_시간_이하이면_만들_수_없다() {
        assertThatThrownBy(() -> new RoomOwnershipProperties(
                        Duration.ofSeconds(30), Duration.ofSeconds(10), Duration.ofSeconds(30)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

package coffeeshout.gamecommon;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class RoomLifecycleEventTest {

    @Test
    void 방_삭제와_이관_이벤트만_방을_닫는다() {
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(new RoomLifecycleEvent.Removed("ABCD").closesRoom())
                    .isTrue();
            softly.assertThat(new RoomLifecycleEvent.Created("호스트", "ABCD").closesRoom())
                    .isFalse();
            softly.assertThat(new RoomLifecycleEvent.HostChanged("ABCD", "새호스트").closesRoom())
                    .isFalse();
            softly.assertThat(new RoomLifecycleEvent.HandedOver("ABCD").closesRoom())
                    .isTrue();
        });
    }
}

package coffeeshout.gamecommon;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class RoomLifecycleEventTest {

    // closesRoom이 true인 이벤트를 처리한 뒤에 방 소유를 반납한다(ADR-0041).
    // 삭제 이벤트가 false면 소유가 반납되지 않아 없는 방의 임대를 계속 연장한다.
    @Test
    void 방_삭제_이벤트만_방을_닫는다() {
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(new RoomLifecycleEvent.Removed("ABCD").closesRoom())
                    .isTrue();
            softly.assertThat(new RoomLifecycleEvent.Created("호스트", "ABCD").closesRoom())
                    .isFalse();
            softly.assertThat(new RoomLifecycleEvent.HostChanged("ABCD", "새호스트").closesRoom())
                    .isFalse();
        });
    }
}

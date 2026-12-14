package coffeeshout.global.redis.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class ReceivedEventIdsTest {

    @Test
    void 처음_받은_eventId는_true를_반환한다() {
        // given
        final ReceivedEventIds receivedEventIds = new ReceivedEventIds(2);

        // when & then
        assertThat(receivedEventIds.add("event-1")).isTrue();
    }

    @Test
    void 기억하고_있는_eventId는_false를_반환한다() {
        // given
        final ReceivedEventIds receivedEventIds = new ReceivedEventIds(2);
        receivedEventIds.add("event-1");

        // when & then
        assertThat(receivedEventIds.add("event-1")).isFalse();
    }

    @Test
    void 기억하는_개수를_넘기면_가장_먼저_받은_eventId부터_잊는다() {
        // given
        final ReceivedEventIds receivedEventIds = new ReceivedEventIds(2);
        receivedEventIds.add("event-1");
        receivedEventIds.add("event-2");

        // when
        receivedEventIds.add("event-3");

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(receivedEventIds.add("event-2")).isFalse();
            softly.assertThat(receivedEventIds.add("event-3")).isFalse();
            softly.assertThat(receivedEventIds.add("event-1")).isTrue();
        });
    }
}

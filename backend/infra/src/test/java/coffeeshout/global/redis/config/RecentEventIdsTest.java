package coffeeshout.global.redis.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class RecentEventIdsTest {

    @Test
    void 처음_받은_eventId는_true를_반환한다() {
        // given
        final RecentEventIds recentEventIds = new RecentEventIds(2);

        // when & then
        assertThat(recentEventIds.add("event-1")).isTrue();
    }

    @Test
    void 기억하고_있는_eventId는_false를_반환한다() {
        // given
        final RecentEventIds recentEventIds = new RecentEventIds(2);
        recentEventIds.add("event-1");

        // when & then
        assertThat(recentEventIds.add("event-1")).isFalse();
    }

    @Test
    void 기억하는_개수를_넘기면_가장_먼저_받은_eventId부터_잊는다() {
        // given
        final RecentEventIds recentEventIds = new RecentEventIds(2);
        recentEventIds.add("event-1");
        recentEventIds.add("event-2");

        // when
        recentEventIds.add("event-3");

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(recentEventIds.add("event-2")).isFalse();
            softly.assertThat(recentEventIds.add("event-3")).isFalse();
            softly.assertThat(recentEventIds.add("event-1")).isTrue();
        });
    }
}

package coffeeshout.global.redis.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import coffeeshout.fixture.BaseEventDummy;
import coffeeshout.global.redis.BaseEvent;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReceivedEventIdRegistryTest {

    private static final String STREAM_KEY = "room:broadcast";
    private static final String OTHER_STREAM_KEY = "minigame";

    private MeterRegistry meterRegistry;
    private ReceivedEventIdRegistry registry;

    @BeforeEach
    void setUp() {
        final RedisStreamProperties properties = mock(RedisStreamProperties.class);
        given(properties.maxLength(STREAM_KEY)).willReturn(100);
        given(properties.maxLength(OTHER_STREAM_KEY)).willReturn(100);
        meterRegistry = new SimpleMeterRegistry();
        registry = new ReceivedEventIdRegistry(properties, meterRegistry);
    }

    @Test
    void 처음_받은_이벤트는_true를_반환한다() {
        // when & then
        assertThat(registry.receive(STREAM_KEY, BaseEventDummy.페이로드("첫 이벤트"))).isTrue();
    }

    @Test
    void 같은_eventId를_다시_받으면_false를_반환하고_중복으로_센다() {
        // given
        final BaseEvent event = BaseEventDummy.페이로드("이벤트");
        registry.receive(STREAM_KEY, event);

        // when
        final boolean firstReceived = registry.receive(STREAM_KEY, event);

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(firstReceived).isFalse();
            softly.assertThat(중복_카운터(STREAM_KEY).count()).isEqualTo(1.0);
        });
    }

    @Test
    void 같은_eventId라도_스트림이_다르면_처음_받은_것으로_본다() {
        // given
        final BaseEvent event = BaseEventDummy.페이로드("이벤트");
        registry.receive(STREAM_KEY, event);

        // when & then
        assertThat(registry.receive(OTHER_STREAM_KEY, event)).isTrue();
    }

    @Test
    void eventId가_없는_이벤트는_매번_처음_받은_것으로_본다() {
        // given
        final BaseEvent event = BaseEventDummy.eventId_없음("eventId 없음");
        registry.receive(STREAM_KEY, event);

        // when & then
        assertThat(registry.receive(STREAM_KEY, event)).isTrue();
    }

    @Test
    void 스트림을_등록하면_중복_카운터를_0으로_노출한다() {
        // when
        registry.register(STREAM_KEY);

        // then
        assertThat(중복_카운터(STREAM_KEY).count()).isZero();
    }

    private Counter 중복_카운터(String streamKey) {
        return meterRegistry
                .get("redis.stream.duplicated")
                .tag("stream", streamKey)
                .counter();
    }
}

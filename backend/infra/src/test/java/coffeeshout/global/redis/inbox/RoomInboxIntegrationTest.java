package coffeeshout.global.redis.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.InfraModuleIntegrationTest;
import coffeeshout.fixture.RoomScopedEventDummy;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.ownership.RoomOwnershipProperties;
import coffeeshout.global.redis.config.RedisStreamResilienceTestConfig.RecordingRoomEventConsumer;
import coffeeshout.global.redis.stream.StreamKey;
import coffeeshout.global.redis.stream.StreamPublisher;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

class RoomInboxIntegrationTest extends InfraModuleIntegrationTest {

    private static final StreamKey ROOM_STREAM = () -> "room";
    private static final Duration QUIET_PERIOD = Duration.ofMillis(500);

    @Autowired
    private StreamPublisher streamPublisher;

    @Autowired
    private RoomOwnership roomOwnership;

    @Autowired
    private RecordingRoomEventConsumer consumer;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private String mine;
    private String others;

    @BeforeEach
    void setUp() {
        mine = UUID.randomUUID().toString();
        others = UUID.randomUUID().toString();
        roomOwnership.claim(mine);
        new RoomOwnership(
                        stringRedisTemplate,
                        new RoomOwnershipProperties(
                                Duration.ofMinutes(10), Duration.ofSeconds(10), Duration.ofHours(1)),
                        new MockEnvironment())
                .claim(others);
    }

    @Test
    void 방_범위_이벤트는_방별_입력_스트림에_쌓이고_만료_시간이_걸린다() {
        // when
        streamPublisher.publish(ROOM_STREAM, RoomScopedEventDummy.방_이벤트(mine));

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(stringRedisTemplate.opsForStream().size(RoomInbox.key(mine)))
                    .isEqualTo(1L);
            softly.assertThat(stringRedisTemplate.getExpire(RoomInbox.key(mine)))
                    .isPositive();
        });
    }

    @Test
    void 소유한_방의_입력만_읽어_처리한다() {
        // given
        final RoomScopedEventDummy owned = RoomScopedEventDummy.방_이벤트(mine);
        final RoomScopedEventDummy ownedElsewhere = RoomScopedEventDummy.방_이벤트(others);

        // when
        streamPublisher.publish(ROOM_STREAM, ownedElsewhere);
        streamPublisher.publish(ROOM_STREAM, owned);

        // then
        await().atMost(Duration.ofSeconds(5))
                .until(() -> consumer.eventIdsOf(mine).contains(owned.eventId()));
        await().during(QUIET_PERIOD)
                .atMost(QUIET_PERIOD.multipliedBy(2))
                .until(() -> consumer.eventIdsOf(others).isEmpty());
    }

    @Test
    void 같은_방의_입력은_발행한_순서대로_처리한다() {
        // given
        final List<RoomScopedEventDummy> events = IntStream.range(0, 50)
                .mapToObj(index -> RoomScopedEventDummy.방_이벤트(mine))
                .toList();

        // when
        events.forEach(event -> streamPublisher.publishAsync(ROOM_STREAM, event));

        // then
        await().atMost(Duration.ofSeconds(5))
                .until(() -> consumer.eventIdsOf(mine).size() == events.size());
        assertThat(consumer.eventIdsOf(mine))
                .containsExactlyElementsOf(
                        events.stream().map(RoomScopedEventDummy::eventId).toList());
    }

    @Test
    void 방을_닫는_이벤트를_처리한_뒤로는_그_방의_입력을_읽지_않는다() {
        // given
        final RoomScopedEventDummy closing = RoomScopedEventDummy.방을_닫는_이벤트(mine);
        final RoomScopedEventDummy afterClose = RoomScopedEventDummy.방_이벤트(mine);
        streamPublisher.publish(ROOM_STREAM, closing);
        await().atMost(Duration.ofSeconds(5)).until(() -> !roomOwnership.owns(mine));

        // when
        streamPublisher.publish(ROOM_STREAM, afterClose);

        // then
        await().during(QUIET_PERIOD)
                .atMost(QUIET_PERIOD.multipliedBy(2))
                .until(() -> !consumer.eventIdsOf(mine).contains(afterClose.eventId()));
    }
}

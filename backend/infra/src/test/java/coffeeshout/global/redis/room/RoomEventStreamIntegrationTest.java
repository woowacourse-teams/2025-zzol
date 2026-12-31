package coffeeshout.global.redis.room;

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
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

class RoomEventStreamIntegrationTest extends InfraModuleIntegrationTest {

    private static final StreamKey ROOM_STREAM = () -> "room";
    private static final Duration QUIET_PERIOD = Duration.ofMillis(500);
    private static final Duration RETRY_OBSERVATION = Duration.ofSeconds(2);

    @Autowired
    private StreamPublisher streamPublisher;

    @Autowired
    private RoomOwnership roomOwnership;

    @Autowired
    private RoomEventSubscriber roomEventSubscriber;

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
        방을_잡고_구독한다(mine);
        new RoomOwnership(
                        stringRedisTemplate,
                        new RoomOwnershipProperties(Duration.ofMinutes(10)),
                        new MockEnvironment(),
                        event -> {})
                .claim(others);
        streamPublisher.publish(ROOM_STREAM, RoomScopedEventDummy.방을_여는_이벤트(mine));
        streamPublisher.publish(ROOM_STREAM, RoomScopedEventDummy.방을_여는_이벤트(others));
        await().atMost(Duration.ofSeconds(5))
                .until(() -> consumer.eventIdsOf(mine).size() == 1);
    }

    @Test
    void 방_범위_이벤트는_방별_입력_스트림에_쌓이고_만료_시간이_걸린다() {
        // when
        streamPublisher.publish(ROOM_STREAM, RoomScopedEventDummy.방_이벤트(mine));

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(stringRedisTemplate.opsForStream().size(RoomEventStream.key(mine)))
                    .isEqualTo(2L);
            softly.assertThat(stringRedisTemplate.getExpire(RoomEventStream.key(mine)))
                    .isPositive();
        });
    }

    @Test
    void 비동기로_방을_열어도_만료_시간이_걸린다() {
        // given
        final String opened = UUID.randomUUID().toString();

        // when
        streamPublisher
                .publishAsync(ROOM_STREAM, RoomScopedEventDummy.방을_여는_이벤트(opened))
                .join();

        // then
        assertThat(stringRedisTemplate.getExpire(RoomEventStream.key(opened))).isPositive();
    }

    @Test
    void 열리지_않은_방의_이벤트는_스트림을_만들지_않는다() {
        // given
        final String unknown = UUID.randomUUID().toString();

        // when
        streamPublisher.publish(ROOM_STREAM, RoomScopedEventDummy.방_이벤트(unknown));
        streamPublisher
                .publishAsync(ROOM_STREAM, RoomScopedEventDummy.방_이벤트(unknown))
                .join();

        // then
        assertThat(stringRedisTemplate.hasKey(RoomEventStream.key(unknown))).isFalse();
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
                .until(() -> consumer.eventIdsOf(mine).size() == events.size() + 1);
        assertThat(consumer.eventIdsOf(mine).stream().skip(1))
                .containsExactlyElementsOf(
                        events.stream().map(RoomScopedEventDummy::eventId).toList());
    }

    @Test
    void 한_방의_처리가_막혀도_다른_방은_처리한다() {
        // given
        final String another = UUID.randomUUID().toString();
        방을_잡고_구독한다(another);
        final CountDownLatch gate = consumer.blockRoom(mine);
        final RoomScopedEventDummy blocked = RoomScopedEventDummy.방_이벤트(mine);
        streamPublisher.publish(ROOM_STREAM, blocked);

        try {
            // when
            streamPublisher.publish(ROOM_STREAM, RoomScopedEventDummy.방을_여는_이벤트(another));

            // then
            await().atMost(Duration.ofSeconds(5))
                    .until(() -> consumer.eventIdsOf(another).size() == 1);
            assertThat(consumer.eventIdsOf(mine)).doesNotContain(blocked.eventId());
        } finally {
            gate.countDown();
        }
    }

    @Test
    void 읽기에_실패해도_구독이_끊기지_않아_그_뒤의_이벤트를_처리한다() {
        // given
        final String broken = UUID.randomUUID().toString();
        실패하는_스트림을_구독한다(broken);

        // when
        final RoomScopedEventDummy event = RoomScopedEventDummy.방을_여는_이벤트(broken);
        stringRedisTemplate.delete(RoomEventStream.key(broken));
        streamPublisher.publish(ROOM_STREAM, event);

        // then
        await().atMost(Duration.ofSeconds(5))
                .until(() -> consumer.eventIdsOf(broken).equals(List.of(event.eventId())));
    }

    @Test
    void 읽기에_계속_실패하면_쉬었다가_다시_읽는다() {
        // given
        final String broken = UUID.randomUUID().toString();
        실패하는_스트림을_구독한다(broken);
        final long failures = 실패한_읽기_수();

        // when
        await().atMost(Duration.ofSeconds(5)).until(() -> 실패한_읽기_수() >= failures + 2);

        // then
        assertThat(실패한_읽기_수()).isLessThan(failures + 10);
        roomOwnership.release(broken);
    }

    @Test
    void 이벤트_처리_밖에서_소유를_반납해도_구독이_끊긴다() {
        // when
        roomOwnership.release(mine);

        // then
        // 구독이 남아 있으면 스트림이 아닌 값을 읽다가 계속 실패한다
        stringRedisTemplate.opsForValue().set(RoomEventStream.key(mine), "스트림이 아닌 값");
        final long failures = 실패한_읽기_수();
        await().during(RETRY_OBSERVATION)
                .atMost(RETRY_OBSERVATION.multipliedBy(2))
                .until(() -> 실패한_읽기_수() == failures);
    }

    @Test
    void 방을_닫는_이벤트를_처리하면_스트림을_지우고_늦게_온_이벤트를_받지_않는다() {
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
        assertThat(stringRedisTemplate.hasKey(RoomEventStream.key(mine))).isFalse();
    }

    private void 방을_잡고_구독한다(String joinCode) {
        roomOwnership.claim(joinCode);
        roomEventSubscriber.subscribe(joinCode, RoomEventStream.FROM_START);
    }

    private void 실패하는_스트림을_구독한다(String joinCode) {
        final long failures = 실패한_읽기_수();
        roomOwnership.claim(joinCode);
        stringRedisTemplate.opsForValue().set(RoomEventStream.key(joinCode), "스트림이 아닌 값");
        roomEventSubscriber.subscribe(joinCode, RoomEventStream.FROM_START);
        await().atMost(Duration.ofSeconds(5)).until(() -> 실패한_읽기_수() > failures);
    }

    private long 실패한_읽기_수() {
        final String stats = stringRedisTemplate
                .execute((RedisCallback<Properties>)
                        connection -> connection.serverCommands().info("commandstats"))
                .getProperty("cmdstat_xread", "");
        return Long.parseLong(stats.replaceAll(".*failed_calls=(\\d+).*", "$1"));
    }
}

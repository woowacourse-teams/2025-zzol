package coffeeshout.global.redis.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.InfraModuleIntegrationTest;
import coffeeshout.fixture.RoomScopedEventDummy;
import coffeeshout.fixture.RoomSnapshotPartFake;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.ownership.RoomOwnershipProperties;
import coffeeshout.global.redis.config.RedisStreamResilienceTestConfig.RecordingRoomEventConsumer;
import coffeeshout.global.redis.stream.StreamKey;
import coffeeshout.global.redis.stream.StreamPublisher;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

class RoomSnapshotServiceIntegrationTest extends InfraModuleIntegrationTest {

    private static final StreamKey ROOM_STREAM = () -> "room";
    private static final Duration TTL = Duration.ofSeconds(30);

    @Autowired
    private RoomSnapshotService roomSnapshotService;

    @Autowired
    private RoomSnapshotStore roomSnapshotStore;

    @Autowired
    private RoomSnapshotPartFake part;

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

    private String joinCode;
    private RoomOwnership others;

    @BeforeEach
    void setUp() {
        joinCode = UUID.randomUUID().toString();
        others = new RoomOwnership(
                stringRedisTemplate,
                new RoomOwnershipProperties(TTL),
                new MockEnvironment().withProperty("room-ownership.advertised-url", "http://10.0.0.2:8080"),
                event -> {});
        방을_연다(joinCode);
    }

    @Nested
    class 저장할_때 {

        @Test
        void 마지막으로_처리한_이벤트까지의_상태를_남기고_그_앞의_이벤트를_스트림에서_지운다() {
            // given
            이벤트를_처리한다(2);
            stringRedisTemplate.expire(RoomEventStream.key(joinCode), Duration.ofMinutes(1));
            final List<String> recordIds = 스트림의_이벤트_ID(joinCode);

            // when
            roomSnapshotService.saveSnapshots();

            // then
            final RoomSnapshot snapshot = roomSnapshotStore.find(joinCode).orElseThrow();
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(recordIds).hasSize(3);
                softly.assertThat(snapshot.lastId()).isEqualTo(recordIds.getLast());
                softly.assertThat(저장된_이벤트(snapshot)).isEqualTo(consumer.eventIdsOf(joinCode));
                softly.assertThat(스트림의_이벤트_ID(joinCode)).containsExactly(recordIds.getLast());
                softly.assertThat(stringRedisTemplate.getExpire(RoomEventStream.key(joinCode)))
                        .isGreaterThan(Duration.ofMinutes(60).toSeconds());
                softly.assertThat(stringRedisTemplate.getExpire(RoomEventStream.snapshotKey(joinCode)))
                        .isGreaterThan(Duration.ofMinutes(60).toSeconds());
            });
        }

        @Test
        void 이벤트를_처리하는_중인_방은_건너뛰고_다른_방은_저장한다() {
            // given
            final String another = UUID.randomUUID().toString();
            방을_연다(another);
            final CountDownLatch gate = consumer.blockRoom(joinCode);
            streamPublisher.publish(ROOM_STREAM, RoomScopedEventDummy.방_이벤트(joinCode));
            await().atMost(Duration.ofSeconds(5)).until(() -> 처리하는_중인가(joinCode));

            try {
                // when
                roomSnapshotService.saveSnapshots();

                // then
                SoftAssertions.assertSoftly(softly -> {
                    softly.assertThat(roomSnapshotStore.find(joinCode)).isEmpty();
                    softly.assertThat(스트림의_이벤트_ID(joinCode)).hasSize(2);
                    softly.assertThat(roomSnapshotStore.find(another)).isPresent();
                });
            } finally {
                gate.countDown();
            }
        }

        @Test
        void 저장할_상태가_없는_방은_스트림도_자르지_않는다() {
            // given
            part.저장하지_않는다(joinCode);
            이벤트를_처리한다(2);

            // when
            roomSnapshotService.saveSnapshots();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(roomSnapshotStore.find(joinCode)).isEmpty();
                softly.assertThat(스트림의_이벤트_ID(joinCode)).hasSize(3);
            });
        }

        @Test
        void 다른_인스턴스가_이어받은_방의_스냅샷과_스트림은_바꾸지_않는다() {
            // given
            roomSnapshotService.saveSnapshots();
            final RoomSnapshot saved = roomSnapshotStore.find(joinCode).orElseThrow();
            이벤트를_처리한다(2);
            만료시킨다(joinCode);
            others.takeExpiredRooms();

            // when
            roomSnapshotService.saveSnapshots();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(roomSnapshotStore.find(joinCode)).contains(saved);
                softly.assertThat(스트림의_이벤트_ID(joinCode)).hasSize(3);
            });
        }

        @Test
        void 닫힌_방의_스냅샷은_늦게_저장해도_다시_생기지_않는다() {
            // given
            final String ownerId = roomOwnership.ownerId(joinCode).orElseThrow();
            roomSnapshotService.saveSnapshots();
            final RoomSnapshot saved = roomSnapshotStore.find(joinCode).orElseThrow();
            roomOwnership.release(joinCode);

            // when
            roomSnapshotStore.save(joinCode, ownerId, saved);

            // then
            assertThat(roomSnapshotStore.find(joinCode)).isEmpty();
        }

        @Test
        void 저장하지_못하는_동안_쌓인_이벤트는_수가_많아도_잘리지_않는다() {
            // given
            part.저장하지_않는다(joinCode);
            final int count = 1_500;

            // when
            CompletableFuture.allOf(IntStream.range(0, count)
                            .mapToObj(index ->
                                    streamPublisher.publishAsync(ROOM_STREAM, RoomScopedEventDummy.방_이벤트(joinCode)))
                            .toArray(CompletableFuture[]::new))
                    .join();

            // then
            assertThat(stringRedisTemplate.opsForStream().size(RoomEventStream.key(joinCode)))
                    .isEqualTo(count + 1L);
        }
    }

    @Nested
    class 이어받을_때 {

        @Test
        void 스냅샷으로_되살리고_스냅샷_뒤의_이벤트만_순서대로_처리한다() {
            // given
            이벤트를_처리한다(2);
            roomSnapshotService.saveSnapshots();
            final List<String> beforeLoss = consumer.eventIdsOf(joinCode);
            다른_인스턴스에_방을_잃는다(joinCode);
            final List<String> whileNoOwner = 이벤트를_발행한다(3);
            만료시킨다(joinCode);

            // when
            roomSnapshotService.takeOverExpiredRooms();

            // then
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(consumer.eventIdsOf(joinCode))
                            .containsExactlyElementsOf(Stream.concat(beforeLoss.stream(), whileNoOwner.stream())
                                    .toList()));
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(part.복원한_이벤트(joinCode)).contains(beforeLoss);
                softly.assertThat(part.타이머를_되살렸는가(joinCode)).isTrue();
                softly.assertThat(roomOwnership.isCurrentOwner(joinCode)).isTrue();
            });
        }

        @Test
        void 스냅샷이_없는_방은_닫는다() {
            // given
            다른_인스턴스에_방을_잃는다(joinCode);
            만료시킨다(joinCode);

            // when
            roomSnapshotService.takeOverExpiredRooms();

            // then
            방이_닫혔다(joinCode);
        }

        @Test
        void 읽을_수_없는_스냅샷만_남은_방은_닫는다() {
            // given
            다른_인스턴스에_방을_잃는다(joinCode);
            stringRedisTemplate.opsForValue().set(RoomEventStream.snapshotKey(joinCode), "{\"parts\":{}}");
            만료시킨다(joinCode);

            // when
            roomSnapshotService.takeOverExpiredRooms();

            // then
            방이_닫혔다(joinCode);
        }

        @Test
        void 되살리다_실패한_방은_메모리에서_버리고_닫는다() {
            // given
            roomSnapshotService.saveSnapshots();
            part.복원에_실패한다(joinCode);
            다른_인스턴스에_방을_잃는다(joinCode);
            만료시킨다(joinCode);

            // when
            roomSnapshotService.takeOverExpiredRooms();

            // then
            방이_닫혔다(joinCode);
            assertThat(part.복원한_이벤트(joinCode)).isEmpty();
        }
    }

    private void 방을_연다(String code) {
        roomOwnership.claim(code);
        roomEventSubscriber.subscribe(code, RoomEventStream.FROM_START);
        streamPublisher.publish(ROOM_STREAM, RoomScopedEventDummy.방을_여는_이벤트(code));
        await().atMost(Duration.ofSeconds(5)).until(() -> 처리를_마쳤는가(code, 1));
    }

    private void 이벤트를_처리한다(int count) {
        final int expected = consumer.eventIdsOf(joinCode).size() + count;
        이벤트를_발행한다(count);
        await().atMost(Duration.ofSeconds(5)).until(() -> 처리를_마쳤는가(joinCode, expected));
    }

    private List<String> 이벤트를_발행한다(int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> {
                    final RoomScopedEventDummy event = RoomScopedEventDummy.방_이벤트(joinCode);
                    streamPublisher.publish(ROOM_STREAM, event);
                    return event.eventId();
                })
                .toList();
    }

    private boolean 처리를_마쳤는가(String code, int count) {
        return consumer.eventIdsOf(code).size() == count && !처리하는_중인가(code);
    }

    private boolean 처리하는_중인가(String code) {
        final RoomEventProgress progress = roomEventSubscriber.progresses().get(code);
        return progress == null || progress.readIfIdle(Optional::of).isEmpty();
    }

    private void 다른_인스턴스에_방을_잃는다(String code) {
        만료시킨다(code);
        others.takeExpiredRooms();
        roomOwnership.renewLeases();
        assertThat(roomOwnership.owns(code)).isFalse();
    }

    private void 만료시킨다(String code) {
        stringRedisTemplate.opsForZSet().add("rooms:lease", code, 0);
    }

    private void 방이_닫혔다(String code) {
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(roomOwnership.hasOwner(code)).isFalse();
            softly.assertThat(stringRedisTemplate.hasKey(RoomEventStream.key(code)))
                    .isFalse();
            softly.assertThat(stringRedisTemplate.hasKey(RoomEventStream.snapshotKey(code)))
                    .isFalse();
            softly.assertThat(part.타이머를_되살렸는가(code)).isFalse();
        });
    }

    private List<String> 스트림의_이벤트_ID(String code) {
        return stringRedisTemplate.opsForStream().range(RoomEventStream.key(code), Range.unbounded()).stream()
                .map(MapRecord::getId)
                .map(RecordId::getValue)
                .toList();
    }

    private Object 저장된_이벤트(RoomSnapshot snapshot) {
        return ((Map<?, ?>) snapshot.parts().get(part.name())).get("eventIds");
    }
}

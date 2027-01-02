package coffeeshout.global.ownership;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.spy;

import coffeeshout.InfraModuleIntegrationTest;
import coffeeshout.global.redis.RoomOwnerKey;
import coffeeshout.global.redis.room.RoomEventStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

class RoomOwnershipIntegrationTest extends InfraModuleIntegrationTest {

    private static final Duration TTL = Duration.ofSeconds(30);
    private static final String LEASE_KEY = "rooms:lease";
    private static final String MY_URL = "http://10.0.0.1:8080";
    private static final String OTHER_URL = "http://10.0.0.2:8080";

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private final List<Object> events = new ArrayList<>();
    private RoomOwnership mine;
    private RoomOwnership others;
    private String joinCode;

    @BeforeEach
    void setUp() {
        events.clear();
        mine = 인스턴스(MY_URL, stringRedisTemplate);
        others = 인스턴스(OTHER_URL, stringRedisTemplate);
        joinCode = UUID.randomUUID().toString();
    }

    @Nested
    class 소유를_잡을_때 {

        @Test
        void 소유한_인스턴스가_없는_방은_잡는다() {
            // when
            final boolean claimed = mine.claim(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(claimed).isTrue();
                softly.assertThat(mine.owns(joinCode)).isTrue();
            });
        }

        @Test
        void 다른_인스턴스가_소유한_방은_잡지_못한다() {
            // given
            others.claim(joinCode);

            // when
            final boolean claimed = mine.claim(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(claimed).isFalse();
                softly.assertThat(mine.owns(joinCode)).isFalse();
            });
        }

        @Test
        void 임대_만료_시각과_소유_인스턴스의_주소를_등록한다() {
            // when
            mine.claim(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(만료_시각(joinCode))
                        .isCloseTo(System.currentTimeMillis() + TTL.toMillis(), within(5_000.0));
                softly.assertThat(others.ownerUrl(joinCode)).contains(MY_URL);
                softly.assertThat(others.hasOwner(joinCode)).isTrue();
            });
        }

        @Test
        void 이미_소유한_방은_다시_잡지_못하고_소유자_ID와_이벤트_스트림이_그대로다() {
            // given
            mine.claim(joinCode);
            final Optional<String> ownerId = mine.ownerId(joinCode);
            이벤트를_쌓는다(joinCode);

            // when
            final boolean claimed = mine.claim(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(claimed).isFalse();
                softly.assertThat(mine.ownerId(joinCode)).isEqualTo(ownerId);
                softly.assertThat(이벤트_스트림이_있는가(joinCode)).isTrue();
            });
        }

        @Test
        void 주소가_같아도_새로_잡으면_소유자_ID가_달라_옛_소유자와_구분된다() {
            // given
            mine.claim(joinCode);
            stringRedisTemplate.opsForHash().delete(RoomOwnerKey.VALUE, joinCode);
            final RoomOwnership restarted = 인스턴스(MY_URL, stringRedisTemplate);

            // when
            restarted.claim(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(restarted.isCurrentOwner(joinCode)).isTrue();
                softly.assertThat(mine.isCurrentOwner(joinCode)).isFalse();
            });
        }

        @Test
        void 새로_잡은_방은_남아_있던_이벤트_스트림과_스냅샷을_지우고_시작한다() {
            // given
            이벤트를_쌓는다(joinCode);
            스냅샷을_남긴다(joinCode);

            // when
            mine.claim(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(이벤트_스트림이_있는가(joinCode)).isFalse();
                softly.assertThat(스냅샷이_있는가(joinCode)).isFalse();
            });
        }
    }

    @Nested
    class 소유를_반납할_때 {

        @Test
        void 반납한_방은_다른_인스턴스가_잡을_수_있다() {
            // given
            mine.claim(joinCode);

            // when
            mine.release(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(mine.owns(joinCode)).isFalse();
                softly.assertThat(others.claim(joinCode)).isTrue();
            });
        }

        @Test
        void 반납하면_한_번만_알린다() {
            // given
            mine.claim(joinCode);

            // when
            mine.release(joinCode);
            mine.release(joinCode);

            // then
            assertThat(events).containsExactly(new RoomOwnershipReleasedEvent(joinCode));
        }

        @Test
        void Valkey에서_지우지_못해도_반납을_알린다() {
            // given
            final StringRedisTemplate failing = spy(stringRedisTemplate);
            final RoomOwnership disconnected = 인스턴스(MY_URL, failing);
            disconnected.claim(joinCode);
            willThrow(new IllegalStateException("반납 실패"))
                    .given(failing)
                    .execute(any(), 방의_스트림을_지우는_키(joinCode), any(Object[].class));

            // when
            assertThatThrownBy(() -> disconnected.release(joinCode)).isInstanceOf(IllegalStateException.class);

            // then
            assertThat(events).containsExactly(new RoomOwnershipReleasedEvent(joinCode));
        }

        @Test
        void 방을_잃은_인스턴스가_반납해도_새_소유자의_기록은_남는다() {
            // given
            mine.claim(joinCode);
            다른_인스턴스가_이어받는다(joinCode);
            이벤트를_쌓는다(joinCode);

            // when
            mine.release(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(mine.owns(joinCode)).isFalse();
                softly.assertThat(others.isCurrentOwner(joinCode)).isTrue();
                softly.assertThat(만료_시각(joinCode)).isNotNull();
                softly.assertThat(이벤트_스트림이_있는가(joinCode)).isTrue();
            });
        }
    }

    @Nested
    class 임대를_연장할_때 {

        @Test
        void 만료됐어도_아무도_가져가지_않은_방은_계속_소유한다() {
            // given
            mine.claim(joinCode);
            만료시킨다(joinCode, 0);

            // when
            mine.renewLeases();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(만료_시각(joinCode)).isGreaterThan(System.currentTimeMillis());
                softly.assertThat(mine.isCurrentOwner(joinCode)).isTrue();
                softly.assertThat(events).isEmpty();
            });
        }

        @Test
        void 다른_인스턴스가_이어받은_방은_내려놓고_한_번만_알린다() {
            // given
            mine.claim(joinCode);
            final String kept = UUID.randomUUID().toString();
            mine.claim(kept);
            다른_인스턴스가_이어받는다(joinCode);

            // when
            mine.renewLeases();
            mine.renewLeases();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(mine.owns(kept)).isTrue();
                softly.assertThat(mine.owns(joinCode)).isFalse();
                softly.assertThat(mine.ownerId(joinCode)).isEmpty();
                softly.assertThat(events).containsExactly(new RoomOwnershipLostEvent(joinCode));
                softly.assertThat(others.isCurrentOwner(joinCode)).isTrue();
            });
        }

        @Test
        void 연장_전이라_방을_가졌다고_믿어도_Valkey에_물으면_잃은_것을_안다() {
            // given
            mine.claim(joinCode);

            // when
            다른_인스턴스가_이어받는다(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(mine.owns(joinCode)).isTrue();
                softly.assertThat(mine.isCurrentOwner(joinCode)).isFalse();
            });
        }
    }

    @Nested
    class 만료된_방을_이어받을_때 {

        @Test
        void 만료된_방만_새_소유자_ID로_가져오고_방의_기록은_남긴다() {
            // given
            final String another = UUID.randomUUID().toString();
            final String alive = UUID.randomUUID().toString();
            List.of(joinCode, another, alive).forEach(code -> {
                others.claim(code);
                이벤트를_쌓는다(code);
                스냅샷을_남긴다(code);
            });
            만료시킨다(joinCode, 0);
            만료시킨다(another, 0);

            // when
            final Map<String, String> taken = mine.takeExpiredRooms();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(taken).containsKeys(joinCode, another).doesNotContainKey(alive);
                softly.assertThat(mine.ownerUrl(joinCode)).contains(MY_URL);
                softly.assertThat(만료_시각(joinCode)).isGreaterThan(System.currentTimeMillis());
                softly.assertThat(이벤트_스트림이_있는가(joinCode)).isTrue();
                softly.assertThat(스냅샷이_있는가(joinCode)).isTrue();
                softly.assertThat(others.isCurrentOwner(joinCode)).isFalse();
                softly.assertThat(others.isCurrentOwner(alive)).isTrue();
            });
        }

        @Test
        void 가져온_방은_소유를_잡아야_연장된다() {
            // given
            others.claim(joinCode);
            만료시킨다(joinCode, 0);
            final String ownerId = mine.takeExpiredRooms().get(joinCode);
            만료시킨다(joinCode, 1);

            // when
            mine.renewLeases();
            final Double beforeHold = 만료_시각(joinCode);
            mine.hold(joinCode, ownerId);
            mine.renewLeases();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(beforeHold).isEqualTo(1);
                softly.assertThat(만료_시각(joinCode)).isGreaterThan(System.currentTimeMillis());
                softly.assertThat(mine.isCurrentOwner(joinCode)).isTrue();
                softly.assertThat(events).isEmpty();
            });
        }

        @Test
        void 가져온_방을_닫으면_기록을_모두_지우고_알리지_않는다() {
            // given
            others.claim(joinCode);
            이벤트를_쌓는다(joinCode);
            스냅샷을_남긴다(joinCode);
            만료시킨다(joinCode, 0);
            final String ownerId = mine.takeExpiredRooms().get(joinCode);

            // when
            mine.unregister(joinCode, ownerId);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(mine.hasOwner(joinCode)).isFalse();
                softly.assertThat(만료_시각(joinCode)).isNull();
                softly.assertThat(이벤트_스트림이_있는가(joinCode)).isFalse();
                softly.assertThat(스냅샷이_있는가(joinCode)).isFalse();
                softly.assertThat(events).isEmpty();
            });
        }

        @Test
        void 연장이_밀려_만료된_자기_방은_가져오지_않는다() {
            // given
            mine.claim(joinCode);
            만료시킨다(joinCode, 0);

            // when
            final Map<String, String> taken = mine.takeExpiredRooms();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(taken).doesNotContainKey(joinCode);
                softly.assertThat(mine.isCurrentOwner(joinCode)).isTrue();
            });
        }

        @Test
        void 자기_주소로_등록됐지만_자기가_들고_있지_않은_방은_가져온다() {
            // given
            인스턴스(MY_URL, stringRedisTemplate).claim(joinCode);
            만료시킨다(joinCode, 0);

            // when
            final Map<String, String> taken = mine.takeExpiredRooms();

            // then
            assertThat(taken).containsKey(joinCode);
        }

        @Test
        void 잃은_방을_정리하는_동안에는_그_방을_되찾지_않는다() {
            // given
            final AtomicBoolean takenDuringCleanup = new AtomicBoolean();
            final AtomicReference<RoomOwnership> self = new AtomicReference<>();
            final AtomicReference<CompletableFuture<Map<String, String>>> taking = new AtomicReference<>();
            self.set(인스턴스(MY_URL, stringRedisTemplate, event -> {
                taking.set(CompletableFuture.supplyAsync(() -> self.get().takeExpiredRooms()));
                takenDuringCleanup.set(끝나는가(taking.get()));
            }));
            self.get().claim(joinCode);
            다른_인스턴스가_이어받는다(joinCode);
            만료시킨다(joinCode, 0);

            // when
            self.get().renewLeases();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(takenDuringCleanup).isFalse();
                softly.assertThat(taking.get().join()).containsKey(joinCode);
            });
        }

        private boolean 끝나는가(CompletableFuture<?> future) {
            try {
                future.get(500, TimeUnit.MILLISECONDS);
                return true;
            } catch (TimeoutException e) {
                return false;
            } catch (InterruptedException | ExecutionException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private RoomOwnership 인스턴스(String url, StringRedisTemplate template) {
        return 인스턴스(url, template, events::add);
    }

    private RoomOwnership 인스턴스(String url, StringRedisTemplate template, ApplicationEventPublisher publisher) {
        return new RoomOwnership(
                template,
                new RoomOwnershipProperties(TTL),
                new MockEnvironment().withProperty("room-ownership.advertised-url", url),
                publisher);
    }

    private void 다른_인스턴스가_이어받는다(String code) {
        stringRedisTemplate.opsForHash().delete(RoomOwnerKey.VALUE, code);
        others.claim(code);
    }

    private void 만료시킨다(String code, long expiredAt) {
        stringRedisTemplate.opsForZSet().add(LEASE_KEY, code, expiredAt);
    }

    private Double 만료_시각(String code) {
        return stringRedisTemplate.opsForZSet().score(LEASE_KEY, code);
    }

    private void 이벤트를_쌓는다(String code) {
        stringRedisTemplate.opsForStream().add(RoomEventStream.key(code), Map.of("payload", "이벤트"));
    }

    private boolean 이벤트_스트림이_있는가(String code) {
        return Boolean.TRUE.equals(stringRedisTemplate.hasKey(RoomEventStream.key(code)));
    }

    private void 스냅샷을_남긴다(String code) {
        stringRedisTemplate.opsForValue().set(RoomEventStream.snapshotKey(code), "{}");
    }

    private boolean 스냅샷이_있는가(String code) {
        return Boolean.TRUE.equals(stringRedisTemplate.hasKey(RoomEventStream.snapshotKey(code)));
    }

    private static List<String> 방의_스트림을_지우는_키(String code) {
        return argThat(keys -> keys != null && keys.contains(RoomEventStream.key(code)));
    }
}

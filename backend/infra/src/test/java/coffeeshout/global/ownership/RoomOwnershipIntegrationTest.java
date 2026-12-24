package coffeeshout.global.ownership;

import static org.assertj.core.api.Assertions.assertThat;

import coffeeshout.InfraModuleIntegrationTest;
import java.time.Duration;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

class RoomOwnershipIntegrationTest extends InfraModuleIntegrationTest {

    private static final Duration LEASE_TTL = Duration.ofSeconds(30);

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private RoomOwnership mine;
    private RoomOwnership others;
    private String joinCode;

    @BeforeEach
    void setUp() {
        final RoomOwnershipProperties properties =
                new RoomOwnershipProperties(LEASE_TTL, Duration.ofSeconds(10), Duration.ofHours(1));
        mine = new RoomOwnership(stringRedisTemplate, properties, new MockEnvironment());
        others = new RoomOwnership(stringRedisTemplate, properties, new MockEnvironment());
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
        void 잡을_때마다_소유_세대가_하나씩_오른다() {
            // given
            mine.claim(joinCode);
            mine.release(joinCode);

            // when
            others.claim(joinCode);

            // then
            assertThat(stringRedisTemplate.opsForValue().get(세대_키())).isEqualTo("2");
        }

        @Test
        void 이미_소유한_방을_다시_잡으면_소유가_유지된다() {
            // given
            mine.claim(joinCode);

            // when
            final boolean claimed = mine.claim(joinCode);

            // then
            assertThat(claimed).isTrue();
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
        void 다른_인스턴스가_이어받은_임대는_지우지_않는다() {
            // given
            mine.claim(joinCode);
            임대가_만료된다();
            others.claim(joinCode);

            // when
            mine.release(joinCode);

            // then
            assertThat(mine.claim(joinCode)).isFalse();
        }
    }

    @Nested
    class 임대를_연장할_때 {

        @Test
        void 소유한_방의_임대_만료_시간을_다시_채운다() {
            // given
            mine.claim(joinCode);
            stringRedisTemplate.expire(임대_키(), Duration.ofSeconds(1));

            // when
            mine.renewLeases();

            // then
            assertThat(stringRedisTemplate.getExpire(임대_키())).isGreaterThan(1L);
        }

        @Test
        void 임대가_만료돼_없으면_다시_잡는다() {
            // given
            mine.claim(joinCode);
            임대가_만료된다();

            // when
            mine.renewLeases();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(mine.owns(joinCode)).isTrue();
                softly.assertThat(others.claim(joinCode)).isFalse();
            });
        }

        @Test
        void 임대가_없는_사이_다른_인스턴스가_잡았다_반납했으면_다시_잡지_않는다() {
            // given
            mine.claim(joinCode);
            임대가_만료된다();
            others.claim(joinCode);
            others.release(joinCode);

            // when
            mine.renewLeases();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(mine.owns(joinCode)).isFalse();
                softly.assertThat(stringRedisTemplate.hasKey(임대_키())).isFalse();
            });
        }

        @Test
        void 다른_인스턴스가_이어받았으면_소유를_내려놓는다() {
            // given
            mine.claim(joinCode);
            임대가_만료된다();
            others.claim(joinCode);

            // when
            mine.renewLeases();
            others.renewLeases();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(mine.owns(joinCode)).isFalse();
                softly.assertThat(others.owns(joinCode)).isTrue();
            });
        }
    }

    private void 임대가_만료된다() {
        stringRedisTemplate.delete(임대_키());
    }

    private String 임대_키() {
        return "room:owner:" + joinCode;
    }

    private String 세대_키() {
        return "room:owner-epoch:" + joinCode;
    }
}

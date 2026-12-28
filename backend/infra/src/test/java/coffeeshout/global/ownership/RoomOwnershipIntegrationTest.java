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

    private static final Duration TTL = Duration.ofSeconds(30);

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private RoomOwnership mine;
    private RoomOwnership others;
    private String joinCode;

    @BeforeEach
    void setUp() {
        final RoomOwnershipProperties properties = new RoomOwnershipProperties(TTL);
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
        void 소유_기록에_만료_시간이_걸린다() {
            // when
            mine.claim(joinCode);

            // then
            assertThat(stringRedisTemplate.getExpire(소유_키())).isBetween(1L, TTL.toSeconds());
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
        void 다른_인스턴스가_잡은_기록은_지우지_않는다() {
            // given
            mine.claim(joinCode);
            소유_기록이_만료된다();
            others.claim(joinCode);

            // when
            mine.release(joinCode);

            // then
            assertThat(mine.claim(joinCode)).isFalse();
        }
    }

    private void 소유_기록이_만료된다() {
        stringRedisTemplate.delete(소유_키());
    }

    private String 소유_키() {
        return "room:owner:" + joinCode;
    }
}

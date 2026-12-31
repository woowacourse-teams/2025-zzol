package coffeeshout.global.ownership;

import java.io.IOException;
import java.time.Duration;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

/**
 * 테스트 프로파일은 임대 시간을 덮어쓰므로 운영 redis.yml을 직접 읽는다(ADR-0042).
 */
class RoomLeaseConfigTest {

    private static final Duration TAKEOVER_LIMIT = Duration.ofMillis(3_500);
    private static final Duration ROUND_TRIP_ALLOWANCE = Duration.ofMillis(100);

    @Test
    void 운영_임대_설정은_3초_500밀리초_안에_방을_넘기고_연장을_한_번_놓쳐도_버틴다() throws IOException {
        // given
        final Binder binder = new Binder(ConfigurationPropertySources.from(
                new YamlPropertySourceLoader().load("redis", new ClassPathResource("config/redis.yml"))));
        final Duration ttl = 임대_설정(binder, "ttl");
        final Duration renewInterval = 임대_설정(binder, "renew-interval");
        final Duration takeoverInterval = 임대_설정(binder, "takeover-interval");

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(ttl.plus(takeoverInterval))
                    .isLessThanOrEqualTo(TAKEOVER_LIMIT.minus(ROUND_TRIP_ALLOWANCE));
            softly.assertThat(renewInterval.multipliedBy(2)).isLessThan(ttl);
        });
    }

    private Duration 임대_설정(Binder binder, String name) {
        return binder.bind("room-ownership." + name, Duration.class).get();
    }
}

package coffeeshout.global.redis.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.InfraModuleIntegrationTest;
import coffeeshout.fixture.BaseEventDummy;
import coffeeshout.global.redis.config.RedisStreamResilienceTestConfig.RecordingDummyEventConsumer;
import coffeeshout.global.redis.stream.StreamPublisher;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RedisStreamDuplicateReceiveIntegrationTest extends InfraModuleIntegrationTest {

    private static final String STREAM_KEY = "minigame";

    @Autowired
    private StreamPublisher streamPublisher;

    @Autowired
    private RecordingDummyEventConsumer consumer;

    @Test
    void 같은_이벤트가_스트림에_두_번_실려도_Consumer는_한_번만_실행한다() {
        // given
        final BaseEventDummy duplicated = BaseEventDummy.페이로드("중복-" + UUID.randomUUID());
        streamPublisher.publish(STREAM_KEY, duplicated);
        streamPublisher.publish(STREAM_KEY, duplicated);

        // when
        final BaseEventDummy last = BaseEventDummy.페이로드("마지막-" + UUID.randomUUID());
        streamPublisher.publish(STREAM_KEY, last);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(consumer.payloads()).contains(last.payload()));

        // then
        assertThat(consumer.payloads()).containsOnlyOnce(duplicated.payload());
    }
}

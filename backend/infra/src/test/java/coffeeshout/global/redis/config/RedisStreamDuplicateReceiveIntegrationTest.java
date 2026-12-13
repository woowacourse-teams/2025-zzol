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

/**
 * 같은 이벤트가 스트림에 두 번 실려도 Consumer는 한 번만 실행되는지 검증한다(#1938).
 * RedisStreamResilienceTestConfig는 베이스 클래스(InfraModuleIntegrationTest)가 임포트한다.
 */
class RedisStreamDuplicateReceiveIntegrationTest extends InfraModuleIntegrationTest {

    private static final String STREAM_KEY = "minigame";

    @Autowired
    private StreamPublisher streamPublisher;

    @Autowired
    private RecordingDummyEventConsumer consumer;

    @Test
    void 같은_이벤트가_스트림에_두_번_실려도_Consumer는_한_번만_실행한다() {
        // given: 재전송된 XADD처럼 같은 이벤트를 두 번 싣는다. 레코드 ID는 서로 다르다
        final BaseEventDummy duplicated = BaseEventDummy.페이로드("중복-" + UUID.randomUUID());
        streamPublisher.publish(STREAM_KEY, duplicated);
        streamPublisher.publish(STREAM_KEY, duplicated);

        // when: 스트림은 순서대로 소비되므로, 뒤에 실은 이벤트가 소비됐으면 앞의 두 레코드도 처리가 끝났다
        final BaseEventDummy last = BaseEventDummy.페이로드("마지막-" + UUID.randomUUID());
        streamPublisher.publish(STREAM_KEY, last);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(consumer.payloads()).contains(last.payload()));

        // then
        assertThat(consumer.payloads()).containsOnlyOnce(duplicated.payload());
    }
}

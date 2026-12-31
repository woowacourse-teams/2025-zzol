package coffeeshout.global.redis.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import coffeeshout.global.config.DelayRemovalSchedulerConfig;
import coffeeshout.global.ownership.RoomOwnership;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

class RoomSnapshotSchedulerTest {

    private static final Duration QUIET_PERIOD = Duration.ofMillis(300);

    private final AtomicInteger saves = new AtomicInteger();
    private final AtomicInteger takeovers = new AtomicInteger();

    @Test
    void 종료가_시작되면_방을_이어받지_않지만_가진_방은_드레인이_끝날_때까지_저장한다() {
        // given
        final DrainFake drain = new DrainFake(() -> {
            final int savesBefore = saves.get();
            final int takeoversBefore = takeovers.get();
            await().during(QUIET_PERIOD)
                    .atMost(QUIET_PERIOD.multipliedBy(3))
                    .until(() -> takeovers.get() == takeoversBefore);
            assertThat(saves.get()).isGreaterThan(savesBefore);
        });
        final AnnotationConfigApplicationContext context = 스냅샷_스케줄러_컨텍스트(drain);
        await().atMost(Duration.ofSeconds(5)).until(() -> saves.get() > 1 && takeovers.get() > 1);

        // when
        context.close();

        // then
        assertThat(drain.passed).isTrue();
    }

    private AnnotationConfigApplicationContext 스냅샷_스케줄러_컨텍스트(DrainFake drain) {
        final RoomOwnership roomOwnership = mock(RoomOwnership.class);
        given(roomOwnership.takeExpiredRooms()).willAnswer(invocation -> {
            takeovers.incrementAndGet();
            return Map.of();
        });
        final RoomEventSubscriber roomEventSubscriber = mock(RoomEventSubscriber.class);
        given(roomEventSubscriber.subscribedJoinCodes()).willAnswer(invocation -> {
            saves.incrementAndGet();
            return Set.of();
        });
        final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "snapshot",
                        Map.of(
                                "redis.room-events.snapshot-interval", "20ms",
                                "room-ownership.takeover-interval", "20ms",
                                "room-ownership.renew-interval", "1h")));
        context.register(DelayRemovalSchedulerConfig.class, RoomSnapshotService.class);
        context.registerBean(RoomOwnership.class, () -> roomOwnership);
        context.registerBean(RoomEventSubscriber.class, () -> roomEventSubscriber);
        context.registerBean(RoomSnapshotStore.class, () -> mock(RoomSnapshotStore.class));
        context.registerBean("redisObjectMapper", ObjectMapper.class, () -> new ObjectMapper());
        context.registerBean(DrainFake.class, () -> drain);
        context.refresh();
        return context;
    }

    private static final class DrainFake implements SmartLifecycle {

        private final Runnable check;
        private volatile boolean passed;
        private volatile boolean running;

        private DrainFake(Runnable check) {
            this.check = check;
        }

        @Override
        public void start() {
            running = true;
        }

        @Override
        public void stop() {
            running = false;
            check.run();
            passed = true;
        }

        @Override
        public boolean isRunning() {
            return running;
        }

        @Override
        public int getPhase() {
            return 0;
        }
    }
}

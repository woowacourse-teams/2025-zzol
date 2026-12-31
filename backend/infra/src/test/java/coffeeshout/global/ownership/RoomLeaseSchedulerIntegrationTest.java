package coffeeshout.global.ownership;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.InfraModuleIntegrationTest;
import coffeeshout.global.config.DelayRemovalSchedulerConfig;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.redis.core.StringRedisTemplate;

class RoomLeaseSchedulerIntegrationTest extends InfraModuleIntegrationTest {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Test
    void 종료가_시작돼도_드레인이_끝날_때까지_임대를_연장한다() {
        // given
        final String joinCode = UUID.randomUUID().toString();
        final DrainFake drain = new DrainFake(() -> 임대가_연장된다(joinCode));
        final AnnotationConfigApplicationContext context = 임대_스케줄러_컨텍스트(drain);
        context.getBean(RoomOwnership.class).claim(joinCode);

        // when
        context.close();

        // then
        assertThat(drain.passed()).isTrue();
    }

    private void 임대가_연장된다(String joinCode) {
        final Double before = 만료_시각(joinCode);
        await().atMost(Duration.ofSeconds(3)).until(() -> 만료_시각(joinCode) > before);
    }

    private Double 만료_시각(String joinCode) {
        return stringRedisTemplate.opsForZSet().score("rooms:lease", joinCode);
    }

    private AnnotationConfigApplicationContext 임대_스케줄러_컨텍스트(DrainFake drain) {
        final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "lease",
                        Map.of("room-ownership.renew-interval", "50ms", "room-ownership.takeover-interval", "1h")));
        context.register(DelayRemovalSchedulerConfig.class, RoomOwnership.class);
        context.registerBean(StringRedisTemplate.class, () -> stringRedisTemplate);
        context.registerBean(RoomOwnershipProperties.class, () -> new RoomOwnershipProperties(Duration.ofSeconds(3)));
        context.registerBean(DrainFake.class, () -> drain);
        context.refresh();
        return context;
    }

    /**
     * 가장 늦게 멈추는 lifecycle 빈. 모든 드레인이 끝난 시점에도 연장이 도는지 본다.
     */
    private static final class DrainFake implements SmartLifecycle {

        private final Runnable check;
        private final AtomicBoolean passed = new AtomicBoolean();
        private volatile boolean running;

        private DrainFake(Runnable check) {
            this.check = check;
        }

        boolean passed() {
            return passed.get();
        }

        @Override
        public void start() {
            running = true;
        }

        @Override
        public void stop() {
            check.run();
            passed.set(true);
            running = false;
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

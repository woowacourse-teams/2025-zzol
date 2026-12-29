package coffeeshout.minigame.infra.persistence;

import static coffeeshout.minigame.domain.MiniGameType.RACING_GAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.minigame.config.MemberRecordCacheProperties;
import coffeeshout.minigame.domain.MiniGameType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ScoreDistributionCacheTest {

    private static final Duration 충분히_긴_시간 = Duration.ofHours(1);

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScoreDistributionQueryFake query = new ScoreDistributionQueryFake();

    @AfterEach
    void tearDown() {
        query.gate.countDown();
        executor.close();
    }

    @Test
    void 동시에_여러_번_조회해도_한_번만_집계한다() throws Exception {
        final ScoreDistributionCache cache = 캐시(충분히_긴_시간);
        query.gate = new CountDownLatch(1);

        final var futures = IntStream.range(0, 20)
                .mapToObj(i -> executor.submit(() -> cache.get(RACING_GAME)))
                .toList();
        await().until(() -> query.calls.get() == 1);
        query.gate.countDown();
        for (var future : futures) {
            future.get();
        }

        assertThat(query.calls).hasValue(1);
    }

    @Test
    void 갱신하는_동안에는_이전_분포를_바로_돌려준다() throws Exception {
        final ScoreDistributionCache cache = 캐시(Duration.ofMillis(50));
        cache.get(RACING_GAME);
        query.gate = new CountDownLatch(1);
        Thread.sleep(80);

        assertThat(cache.get(RACING_GAME).average()).isEqualTo(1L);

        query.gate.countDown();
        await().untilAsserted(() -> assertThat(cache.get(RACING_GAME).average()).isGreaterThan(1L));
    }

    @Test
    void 갱신에_실패하면_이전_분포를_유지한다() throws Exception {
        final ScoreDistributionCache cache = 캐시(Duration.ofMillis(50));
        cache.get(RACING_GAME);
        query.failing = true;
        Thread.sleep(80);

        cache.get(RACING_GAME);
        await().until(() -> query.calls.get() >= 2);

        assertThat(cache.get(RACING_GAME).average()).isEqualTo(1L);
    }

    private ScoreDistributionCache 캐시(Duration refreshAfterWrite) {
        return new ScoreDistributionCache(
                query,
                new MemberRecordCacheProperties(refreshAfterWrite, 충분히_긴_시간),
                executor,
                new SimpleMeterRegistry());
    }

    private static class ScoreDistributionQueryFake extends ScoreDistributionQuery {

        private final AtomicInteger calls = new AtomicInteger();
        private volatile CountDownLatch gate = new CountDownLatch(0);
        private volatile boolean failing;

        ScoreDistributionQueryFake() {
            super(null);
        }

        @Override
        Map<MiniGameType, ScoreDistribution> findAll() {
            final long call = calls.incrementAndGet();
            try {
                gate.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            if (failing) {
                throw new IllegalStateException("집계 실패");
            }
            return Map.of(RACING_GAME, new ScoreDistribution(RACING_GAME, List.of(100L), call));
        }
    }
}

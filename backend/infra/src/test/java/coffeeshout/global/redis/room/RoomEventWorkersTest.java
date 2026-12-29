package coffeeshout.global.redis.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RoomEventWorkersTest {

    private static final int QUEUE_CAPACITY = 2;

    private final RoomEventWorkers workers = new RoomEventWorkers(
            new RoomEventProperties(1000, 100, Duration.ofMillis(100), Duration.ofMinutes(10), 2, QUEUE_CAPACITY));
    private final CountDownLatch blocked = new CountDownLatch(1);

    @AfterEach
    void tearDown() {
        blocked.countDown();
        workers.shutdown();
    }

    @Test
    void 대기열보다_많이_맡겨도_버리지_않고_맡긴_순서대로_처리한다() {
        // given
        final List<Integer> handled = new CopyOnWriteArrayList<>();
        final List<Integer> tasks = IntStream.range(0, 100).boxed().toList();

        // when
        tasks.forEach(task -> workers.execute("A", () -> handled.add(task)));

        // then
        await().atMost(Duration.ofSeconds(5)).until(() -> handled.size() == tasks.size());
        assertThat(handled).containsExactlyElementsOf(tasks);
    }

    @Test
    void 한_방이_막혀도_다른_작업_스레드의_방은_처리한다() {
        // given
        final List<String> handled = new CopyOnWriteArrayList<>();
        workers.execute("A", this::waitUntilReleased);

        // when
        workers.execute("B", () -> handled.add("B"));

        // then
        await().atMost(Duration.ofSeconds(5)).until(() -> handled.contains("B"));
    }

    private void waitUntilReleased() {
        try {
            blocked.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

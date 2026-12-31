package coffeeshout.global.redis.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RoomEventProgressTest {

    private static final String OWNER_ID = "http://10.0.0.1:8080#1";

    private RoomEventProgress progress;

    @BeforeEach
    void setUp() {
        progress = new RoomEventProgress(OWNER_ID, "0-0");
    }

    @Test
    void 처리하는_중에는_기다리지_않고_비어_있는_값을_준다() {
        // given
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch gate = new CountDownLatch(1);
        final CompletableFuture<Void> handling = CompletableFuture.runAsync(() -> progress.handle("1-0", () -> {
            started.countDown();
            기다린다(gate);
        }));
        기다린다(started);

        // when
        final Optional<RoomEventPosition> whileHandling = progress.readBetweenEvents(Optional::of);
        gate.countDown();
        handling.join();

        // then
        assertThat(whileHandling).isEmpty();
        assertThat(progress.readBetweenEvents(Optional::of)).contains(new RoomEventPosition(OWNER_ID, "1-0"));
    }

    @Test
    void 읽는_중에는_이벤트를_처리하지_않는다() {
        // given
        final CountDownLatch handled = new CountDownLatch(1);

        // when
        final Optional<Long> remainingWhileReading = progress.readBetweenEvents(position -> {
            CompletableFuture.runAsync(() -> progress.handle("1-0", handled::countDown));
            return Optional.of(기다린다(handled, 300));
        });

        // then
        assertThat(remainingWhileReading).contains(1L);
        기다린다(handled);
    }

    @Test
    void 닫은_뒤에는_이벤트를_처리하지_않고_읽지도_않는다() {
        // given
        final CountDownLatch handled = new CountDownLatch(1);
        progress.close();

        // when
        progress.handle("1-0", handled::countDown);

        // then
        assertThat(handled.getCount()).isEqualTo(1);
        assertThat(progress.readBetweenEvents(Optional::of)).isEmpty();
    }

    private static void 기다린다(CountDownLatch latch) {
        assertThat(기다린다(latch, 5_000)).isZero();
    }

    private static long 기다린다(CountDownLatch latch, long millis) {
        try {
            latch.await(millis, TimeUnit.MILLISECONDS);
            return latch.getCount();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}

package coffeeshout.global.redis.room;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

class RoomEventWorkers {

    private final List<ExecutorService> workers;

    RoomEventWorkers(int count, int queueCapacity) {
        this.workers = IntStream.range(0, count)
                .mapToObj(index -> newWorker(index, queueCapacity))
                .toList();
    }

    void execute(String joinCode, Runnable task) {
        workers.get(Math.floorMod(joinCode.hashCode(), workers.size())).execute(task);
    }

    void shutdown() {
        workers.forEach(ExecutorService::shutdown);
    }

    private static ExecutorService newWorker(int index, int queueCapacity) {
        return new ThreadPoolExecutor(
                1,
                1,
                0,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(queueCapacity),
                Thread.ofPlatform()
                        .name("room-events-worker-" + index)
                        .daemon(true)
                        .factory(),
                RoomEventWorkers::waitForSpace);
    }

    private static void waitForSpace(Runnable task, ThreadPoolExecutor worker) {
        try {
            worker.getQueue().put(task);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

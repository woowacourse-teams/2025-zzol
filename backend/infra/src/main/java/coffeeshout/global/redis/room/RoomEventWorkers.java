package coffeeshout.global.redis.room;

import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.stream.IntStream;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

@Component
public class RoomEventWorkers {

    private final List<ThreadPoolTaskExecutor> workers;

    public RoomEventWorkers(RoomEventProperties properties) {
        this.workers = IntStream.range(0, properties.workers())
                .mapToObj(index -> newWorker(index, properties.workerQueueCapacity()))
                .toList();
    }

    public void execute(String joinCode, Runnable task) {
        workers.get(Math.floorMod(joinCode.hashCode(), workers.size())).execute(task);
    }

    @PreDestroy
    public void shutdown() {
        workers.forEach(ThreadPoolTaskExecutor::shutdown);
    }

    private static ThreadPoolTaskExecutor newWorker(int index, int queueCapacity) {
        final ThreadPoolTaskExecutor worker = new ThreadPoolTaskExecutor();
        worker.setCorePoolSize(1);
        worker.setMaxPoolSize(1);
        worker.setQueueCapacity(queueCapacity);
        worker.setThreadNamePrefix("room-events-worker-" + index + "-");
        worker.setDaemon(true);
        worker.setWaitForTasksToCompleteOnShutdown(true);
        worker.setRejectedExecutionHandler(RoomEventWorkers::waitForSpace);
        worker.initialize();
        return worker;
    }

    private static void waitForSpace(Runnable task, ThreadPoolExecutor worker) {
        try {
            worker.getQueue().put(task);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

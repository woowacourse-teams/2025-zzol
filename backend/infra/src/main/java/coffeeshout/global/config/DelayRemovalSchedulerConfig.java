package coffeeshout.global.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@EnableScheduling
@Slf4j
public class DelayRemovalSchedulerConfig {

    @Bean(name = "delayRemovalScheduler")
    @Profile("!test")
    public TaskScheduler delayRemovalScheduler() {
        final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();

        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("delay-removal-task-");
        scheduler.setDaemon(false);
        scheduler.setErrorHandler(t -> log.error("스케줄 실행 중 예외가 발생했습니다.", t));
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(30);

        scheduler.initialize();
        scheduler.getScheduledThreadPoolExecutor().setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return scheduler;
    }

    @Bean(name = "roomLeaseScheduler")
    public TaskScheduler roomLeaseScheduler() {
        final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("room-lease-");
        // 기본값이면 종료가 시작되자마자 멈춘다. 드레인 동안 연장이 끊기면 아직 처리 중인 방을 다른 인스턴스가 가져간다
        scheduler.setAcceptTasksAfterContextClose(true);
        return scheduler;
    }

    @Bean(name = "roomSnapshotScheduler")
    public TaskScheduler roomSnapshotScheduler() {
        final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("room-snapshot-");
        scheduler.setAcceptTasksAfterContextClose(true);
        return scheduler;
    }

    @Bean(name = "roomTakeoverScheduler")
    public TaskScheduler roomTakeoverScheduler() {
        final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("room-takeover-");
        return scheduler;
    }
}

package coffeeshout.global.ownership;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Slf4j
@Configuration
public class RoomOwnershipSchedulerConfig {

    @Bean(name = "roomOwnershipScheduler")
    @Profile("!test")
    public TaskScheduler roomOwnershipScheduler() {
        final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("room-ownership-renew-");
        scheduler.setErrorHandler(t -> log.error("방 소유 임대 연장 중 예외가 발생했습니다.", t));
        scheduler.initialize();
        return scheduler;
    }
}

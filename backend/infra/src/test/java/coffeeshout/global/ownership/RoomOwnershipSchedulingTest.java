package coffeeshout.global.ownership;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import coffeeshout.InfraModuleIntegrationTest;
import java.time.Instant;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.TaskScheduler;

class RoomOwnershipSchedulingTest extends InfraModuleIntegrationTest {

    @Autowired
    @Qualifier("roomOwnershipScheduler")
    private TaskScheduler roomOwnershipScheduler;

    @Autowired
    @Qualifier("taskScheduler")
    private TaskScheduler sharedScheduler;

    @Autowired
    private RoomOwnershipProperties properties;

    @Test
    void 임대_연장은_공유_스케줄러가_아닌_전용_스케줄러에서_돈다() {
        SoftAssertions.assertSoftly(softly -> {
            softly.check(() -> verify(roomOwnershipScheduler, atLeastOnce())
                    .scheduleWithFixedDelay(any(Runnable.class), any(Instant.class), eq(properties.renewInterval())));
            softly.check(() -> verify(sharedScheduler, never())
                    .scheduleWithFixedDelay(any(Runnable.class), any(Instant.class), eq(properties.renewInterval())));
        });
    }
}

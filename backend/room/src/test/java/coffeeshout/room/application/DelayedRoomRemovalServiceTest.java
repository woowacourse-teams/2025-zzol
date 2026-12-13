package coffeeshout.room.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.application.service.DelayedRoomRemovalService;
import coffeeshout.room.application.service.RoomCommandService;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.websocket.WsRecoveryService;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.TaskScheduler;

@ExtendWith(MockitoExtension.class)
class DelayedRoomRemovalServiceTest {

    private static final Duration FINISHED_REMOVAL_DELAY = Duration.ofSeconds(30);

    @Mock
    RoomCommandService roomCommandService;

    @Mock
    TaskScheduler taskScheduler;

    @Mock
    WsRecoveryService wsRecoveryService;

    @Mock
    StreamPublisher streamPublisher;

    @Mock
    RoomOwnership roomOwnership;

    @SuppressWarnings({"rawtypes"})
    ScheduledFuture scheduledFuture = mock(ScheduledFuture.class);

    DelayedRoomRemovalService delayedRoomRemovalService;

    JoinCode joinCode;

    @BeforeEach
    void setUp() {
        Duration removalDelay = Duration.ofHours(1);

        delayedRoomRemovalService = new DelayedRoomRemovalService(
                taskScheduler,
                removalDelay,
                FINISHED_REMOVAL_DELAY,
                roomCommandService,
                wsRecoveryService,
                streamPublisher,
                roomOwnership);

        joinCode = new JoinCode("ABCD");
    }

    @Nested
    class 방_지연_삭제_스케줄링 {

        @Test
        @SuppressWarnings("unchecked")
        void 정상적으로_지연_삭제를_스케줄링한다() {
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willReturn(scheduledFuture);

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            then(taskScheduler).should().schedule(any(Runnable.class), any(Instant.class));
        }

        @Test
        @SuppressWarnings("unchecked")
        void 서로_다른_방은_독립적으로_스케줄링된다() {
            JoinCode joinCode1 = new JoinCode("ABCD");
            JoinCode joinCode2 = new JoinCode("FGHK");
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willReturn(scheduledFuture);

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode1);
            delayedRoomRemovalService.scheduleRemoveRoom(joinCode2);

            then(taskScheduler).should(times(2)).schedule(any(Runnable.class), any(Instant.class));
        }

        @Test
        @SuppressWarnings("unchecked")
        void 게임이_끝난_방은_최대_수명이_아니라_짧은_지연으로_예약한다() {
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willReturn(scheduledFuture);
            final Instant before = Instant.now();

            delayedRoomRemovalService.scheduleRemoveFinishedRoom(joinCode);

            final ArgumentCaptor<Instant> startCaptor = ArgumentCaptor.forClass(Instant.class);
            then(taskScheduler).should().schedule(any(Runnable.class), startCaptor.capture());
            assertThat(startCaptor.getValue())
                    .isBetween(
                            before.plus(FINISHED_REMOVAL_DELAY), Instant.now().plus(FINISHED_REMOVAL_DELAY));
        }
    }

    @Nested
    class 실제_삭제_실행_시뮬레이션 {

        @Test
        @SuppressWarnings("unchecked")
        void RoomCommandService가_정상_호출된다() {
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            then(roomCommandService).should().delete(joinCode);
        }

        @Test
        @SuppressWarnings("unchecked")
        void RoomCommandService에서_예외_발생해도_안전하게_처리한다() {
            willThrow(new RuntimeException("방 삭제 실패")).given(roomCommandService).delete(any(JoinCode.class));

            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            then(roomCommandService).should().delete(joinCode);
        }
    }

    @Nested
    class 방_삭제_이벤트_발행 {

        @Test
        @SuppressWarnings("unchecked")
        void 삭제_완료_후_RoomLifecycleEvent_Removed를_발행한다() {
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            final ArgumentCaptor<RoomLifecycleEvent.Removed> eventCaptor =
                    ArgumentCaptor.forClass(RoomLifecycleEvent.Removed.class);
            then(streamPublisher).should().publish(eq(RoomStreamKey.BROADCAST), eventCaptor.capture());
            assertThat(eventCaptor.getValue().joinCode()).isEqualTo(joinCode.getValue());
        }

        @Test
        @SuppressWarnings("unchecked")
        void 삭제_실패_시_이벤트를_발행하지_않는다() {
            willThrow(new RuntimeException("방 삭제 실패")).given(roomCommandService).delete(any(JoinCode.class));

            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            verifyNoInteractions(streamPublisher);
        }

        // 소유는 삭제 이벤트를 처리한 뒤에 반납된다(EventDispatcher). 여기서 먼저 반납하면 그 이벤트를 건너뛴다.
        @Test
        @SuppressWarnings("unchecked")
        void 이벤트를_발행하면_소유를_직접_반납하지_않는다() {
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            verifyNoInteractions(roomOwnership);
        }

        // 이벤트가 나가지 않으면 반납할 계기가 없어 임대를 계속 연장한다.
        @Test
        @SuppressWarnings("unchecked")
        void 이벤트_발행에_실패하면_소유를_바로_반납한다() {
            willThrow(new RuntimeException("발행 실패"))
                    .given(streamPublisher)
                    .publish(eq(RoomStreamKey.BROADCAST), any(RoomLifecycleEvent.Removed.class));
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            then(roomOwnership).should().release(joinCode.getValue());
        }
    }
}

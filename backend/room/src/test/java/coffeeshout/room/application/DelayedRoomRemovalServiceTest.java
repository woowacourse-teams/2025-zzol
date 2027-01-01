package coffeeshout.room.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.ownership.RoomOwnershipLostEvent;
import coffeeshout.global.ownership.RoomOwnershipReleasedEvent;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.application.service.DelayedRoomRemovalService;
import coffeeshout.room.application.service.RoomCommandService;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.websocket.WsRecoveryService;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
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
        lenient().when(roomOwnership.isCurrentOwner("ABCD")).thenReturn(true);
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

            then(roomOwnership).should(never()).release(any());
        }

        @Test
        @SuppressWarnings("unchecked")
        void 다른_인스턴스가_이어받은_방은_퇴장을_알리지_않고_메모리에서만_버린다() {
            given(roomOwnership.isCurrentOwner("ABCD")).willReturn(false);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            then(roomCommandService).should().discard(joinCode);
            then(roomCommandService).should(never()).delete(any());
            verifyNoInteractions(wsRecoveryService, streamPublisher);
        }

        @Test
        @SuppressWarnings("unchecked")
        void 예약한_뒤에_같은_코드로_새로_잡은_방은_지우지_않는다() {
            given(roomOwnership.ownerId("ABCD"))
                    .willReturn(Optional.of("http://10.0.0.1:8080#1"), Optional.of("http://10.0.0.1:8080#2"));
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            verifyNoInteractions(roomCommandService, wsRecoveryService, streamPublisher);
            then(roomOwnership).should(never()).release(any());
        }

        @Test
        void 소유를_잃으면_예약하지_않고_바로_메모리의_방을_버린다() {
            delayedRoomRemovalService.discardLostRoom(new RoomOwnershipLostEvent("ABCD"));

            then(roomCommandService).should().discard(joinCode);
            verifyNoInteractions(taskScheduler, wsRecoveryService, streamPublisher);
        }

        @Test
        void 소유를_반납하면_메모리에_남은_방을_버린다() {
            delayedRoomRemovalService.discardReleasedRoom(new RoomOwnershipReleasedEvent("ABCD"));

            then(roomCommandService).should().discard(joinCode);
        }

        @Test
        @SuppressWarnings("unchecked")
        void 소유를_확인하지_못하면_이벤트_없이_소유를_반납한다() {
            given(roomOwnership.isCurrentOwner("ABCD")).willThrow(new RuntimeException("Valkey 장애"));
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedRoomRemovalService.scheduleRemoveRoom(joinCode);

            then(roomOwnership).should().release("ABCD");
            verifyNoInteractions(streamPublisher);
        }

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

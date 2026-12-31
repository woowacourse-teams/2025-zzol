package coffeeshout.room.infra.websocket;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.exception.custom.BusinessException;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.room.application.service.RoomService;
import coffeeshout.websocket.StompSessionManager;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.TaskScheduler;

@ExtendWith(MockitoExtension.class)
class DelayedPlayerRemovalServiceTest {

    private static final Duration TEST_REMOVAL_DELAY = Duration.ofMillis(100);

    @Mock
    private TaskScheduler taskScheduler;

    @Mock
    private PlayerDisconnectionService playerDisconnectionService;

    @Mock
    private RoomService roomService;

    @Mock
    private StompSessionManager sessionManager;

    @Mock
    @SuppressWarnings("rawtypes")
    private ScheduledFuture scheduledFuture;

    @Mock
    private RoomOwnership roomOwnership;

    private DelayedPlayerRemovalService delayedPlayerRemovalService;

    private final String playerKey = "ABC23:김철수";
    private final String sessionId = "session-123";
    private final String reason = "CLIENT_DISCONNECT";

    @BeforeEach
    void setUp() {
        lenient().when(roomOwnership.owns(anyString())).thenReturn(true);
        lenient().when(roomOwnership.isCurrentOwner(anyString())).thenReturn(true);
        delayedPlayerRemovalService = new DelayedPlayerRemovalService(
                taskScheduler,
                TEST_REMOVAL_DELAY,
                playerDisconnectionService,
                sessionManager,
                roomService,
                roomOwnership);
    }

    @Nested
    class 플레이어_지연_삭제_스케줄링 {

        @Test
        @SuppressWarnings("unchecked")
        void 정상적으로_지연_삭제를_스케줄링한다() {
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willReturn(scheduledFuture);

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            then(taskScheduler).should().schedule(any(Runnable.class), any(Instant.class));
        }

        @Test
        @SuppressWarnings("unchecked")
        void 같은_플레이어를_두_번_예약하면_앞선_예약을_취소한다() {
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willReturn(scheduledFuture);

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);
            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, "session-456", reason);

            // 취소하지 않으면 앞선 태스크가 고아로 살아남아 제거가 두 번 실행된다
            then(scheduledFuture).should().cancel(false);
        }

        @Test
        @SuppressWarnings("unchecked")
        void 게임중이면_지연_삭제를_스케줄링_안한다() {
            given(roomService.isReadyState("ABC23")).willReturn(false);

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            then(taskScheduler).should(never()).schedule(any(Runnable.class), any(Instant.class));
            then(playerDisconnectionService).should(never()).cancelReady(any());
        }

        @Test
        void 방이_READY가_아니면_세션_매핑을_즉시_제거한다() {
            given(roomService.isReadyState("ABC23")).willReturn(false);

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            then(sessionManager).should().removeSession(sessionId);
        }

        @Test
        void 방이_이미_삭제됐어도_세션_매핑을_제거한다() {
            given(roomService.isReadyState("ABC23"))
                    .willThrow(new BusinessException(GlobalErrorCode.NOT_EXIST, "방이 존재하지 않습니다."));

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            then(sessionManager).should().removeSession(sessionId);
            then(taskScheduler).should(never()).schedule(any(Runnable.class), any(Instant.class));
        }

        @Test
        @SuppressWarnings("unchecked")
        void 서로_다른_플레이어는_독립적으로_스케줄링된다() {
            String anotherPlayerKey = "DEF456:박영희";
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(roomService.isReadyState("DEF456")).willReturn(true);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willReturn(scheduledFuture);

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);
            delayedPlayerRemovalService.schedulePlayerRemoval(anotherPlayerKey, "session-456", reason);

            then(taskScheduler).should(times(2)).schedule(any(Runnable.class), any(Instant.class));
        }
    }

    @Nested
    class 지연_삭제_취소 {

        @Test
        @SuppressWarnings("unchecked")
        void 스케줄된_삭제를_정상적으로_취소한다() {
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willReturn(scheduledFuture);
            given(scheduledFuture.isDone()).willReturn(false);

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);
            delayedPlayerRemovalService.cancelScheduledRemoval(playerKey);

            then(scheduledFuture).should().cancel(false);
        }

        @Test
        @SuppressWarnings("unchecked")
        void 이미_완료된_스케줄은_취소하지_않는다() {
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willReturn(scheduledFuture);
            given(scheduledFuture.isDone()).willReturn(true);

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);
            delayedPlayerRemovalService.cancelScheduledRemoval(playerKey);

            then(scheduledFuture).should(never()).cancel(false);
        }

        @Test
        void 존재하지_않는_플레이어의_취소_요청은_무시한다() {
            delayedPlayerRemovalService.cancelScheduledRemoval("없는플레이어");

            then(scheduledFuture).should(never()).cancel(false);
        }
    }

    @Nested
    class 소유하지_않은_인스턴스 {

        @BeforeEach
        void setUp() {
            given(roomOwnership.owns("ABC23")).willReturn(false);
        }

        @Test
        @SuppressWarnings("unchecked")
        void 소유자가_살아_있으면_재접속_유예를_위해_예약하지만_방은_바꾸지_않는다() {
            // given
            given(roomOwnership.hasOwner("ABC23")).willReturn(true);
            given(roomOwnership.isCurrentOwner("ABC23")).willReturn(false);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            // when
            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            // then
            then(playerDisconnectionService).should(never()).cancelReady(any());
            then(playerDisconnectionService).should(never()).handlePlayerDisconnection(any(), any(), any());
            then(sessionManager).should().removeSession(sessionId);
        }

        @Test
        @SuppressWarnings("unchecked")
        void 유예_중에_게임_중인_방을_이어받았으면_플레이어를_제거하지_않는다() {
            // given
            given(roomOwnership.hasOwner("ABC23")).willReturn(true);
            given(roomOwnership.isCurrentOwner("ABC23")).willReturn(true);
            given(roomService.isReadyState("ABC23")).willReturn(false);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            // when
            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            // then
            then(playerDisconnectionService).should(never()).handlePlayerDisconnection(any(), any(), any());
            then(sessionManager).should().removeSession(sessionId);
        }

        @Test
        void 소유자가_없으면_세션_매핑을_즉시_제거한다() {
            // given
            given(roomOwnership.hasOwner("ABC23")).willReturn(false);

            // when
            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            // then
            then(taskScheduler).should(never()).schedule(any(Runnable.class), any(Instant.class));
            then(sessionManager).should().removeSession(sessionId);
        }
    }

    @Nested
    class 실제_삭제_실행_시뮬레이션 {

        @Test
        @SuppressWarnings("unchecked")
        void PlayerDisconnectionService가_정상_호출된다() {
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            then(playerDisconnectionService).should().handlePlayerDisconnection(playerKey, sessionId, reason);
            then(sessionManager).should().removeSession(sessionId);
        }

        @Test
        @SuppressWarnings("unchecked")
        void 유예_중에_다른_인스턴스가_방을_이어받았으면_플레이어를_제거하지_않는다() {
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(roomOwnership.isCurrentOwner("ABC23")).willReturn(false);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            then(playerDisconnectionService).should(never()).handlePlayerDisconnection(any(), any(), any());
            then(sessionManager).should().removeSession(sessionId);
        }

        @Test
        @SuppressWarnings("unchecked")
        void 유예_중에_게임이_시작됐으면_플레이어를_제거하지_않는다() {
            given(roomService.isReadyState("ABC23")).willReturn(true, false);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            then(playerDisconnectionService).should(never()).handlePlayerDisconnection(any(), any(), any());
            then(sessionManager).should().removeSession(sessionId);
        }

        @Test
        @SuppressWarnings("unchecked")
        void 유예_중에_다른_세션으로_다시_연결했으면_플레이어를_제거하지_않는다() {
            final StompSessionManager realSessionManager = new StompSessionManager();
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        realSessionManager.registerPlayerSession(playerKey, "session-456");
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            new DelayedPlayerRemovalService(
                            taskScheduler,
                            TEST_REMOVAL_DELAY,
                            playerDisconnectionService,
                            realSessionManager,
                            roomService,
                            roomOwnership)
                    .schedulePlayerRemoval(playerKey, sessionId, reason);

            then(playerDisconnectionService).should(never()).handlePlayerDisconnection(any(), any(), any());
        }

        @Test
        @SuppressWarnings("unchecked")
        void 소유를_확인하지_못하면_플레이어는_두고_세션_매핑만_제거한다() {
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(roomOwnership.isCurrentOwner("ABC23")).willThrow(new RuntimeException("Valkey 장애"));
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            then(playerDisconnectionService).should(never()).handlePlayerDisconnection(any(), any(), any());
            then(sessionManager).should().removeSession(sessionId);
        }

        @Test
        @SuppressWarnings("unchecked")
        void PlayerDisconnectionService에서_예외_발생해도_안전하게_처리한다() {
            given(roomService.isReadyState("ABC23")).willReturn(true);
            willThrow(new RuntimeException("플레이어 삭제 실패"))
                    .given(playerDisconnectionService)
                    .handlePlayerDisconnection(any(), any(), any());

            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willAnswer(invocation -> {
                        Runnable task = invocation.getArgument(0);
                        task.run();
                        return scheduledFuture;
                    });

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);

            then(playerDisconnectionService).should().handlePlayerDisconnection(playerKey, sessionId, reason);
            then(sessionManager).should().removeSession(sessionId);
        }
    }

    @Nested
    class 동시성_시나리오 {

        @Test
        @SuppressWarnings("unchecked")
        void 스케줄링_중_취소_요청이_와도_안전하게_처리한다() {
            given(roomService.isReadyState("ABC23")).willReturn(true);
            given(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                    .willReturn(scheduledFuture);
            given(scheduledFuture.isDone()).willReturn(false);

            delayedPlayerRemovalService.schedulePlayerRemoval(playerKey, sessionId, reason);
            delayedPlayerRemovalService.cancelScheduledRemoval(playerKey);

            then(scheduledFuture).should().cancel(false);
        }
    }
}

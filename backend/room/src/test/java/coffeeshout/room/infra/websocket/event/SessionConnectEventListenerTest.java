package coffeeshout.room.infra.websocket.event;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import coffeeshout.global.exception.custom.BusinessException;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.BaseEvent;
import coffeeshout.global.redis.stream.StreamKey;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.application.service.RoomQueryService;
import coffeeshout.room.domain.RoomErrorCode;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.websocket.StompSessionManager;
import coffeeshout.websocket.event.player.PlayerReconnectedEvent;
import coffeeshout.websocket.metric.WebSocketMetricService;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.support.GenericMessage;
import org.springframework.web.socket.messaging.SessionConnectedEvent;

@ExtendWith(MockitoExtension.class)
class SessionConnectEventListenerTest {

    @Mock
    private WebSocketMetricService webSocketMetricService;

    @Mock
    private StreamPublisher streamPublisher;

    @Mock
    private RoomQueryService roomQueryService;

    @Mock
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    @Mock
    private StompSessionManager sessionManager;

    @Mock
    private RoomOwnership roomOwnership;

    private SessionConnectEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new SessionConnectEventListener(
                webSocketMetricService,
                streamPublisher,
                roomQueryService,
                roomOwnership,
                eventPublisher,
                sessionManager);
    }

    private SessionConnectedEvent eventWith(String principalName) {
        final MessageHeaders headers = new MessageHeaders(Map.of("simpSessionId", "session-1"));
        final Message<byte[]> message = new GenericMessage<>(new byte[0], headers);
        return new SessionConnectedEvent(this, message, () -> principalName);
    }

    @Nested
    class 룸_세션_토큰으로_연결한_경우 {

        @Test
        void 유효한_PlayerKey_형식이면_룸_조회와_세션_등록_이벤트를_발행한다() {
            final SessionConnectedEvent event = eventWith("ABCD:홍길동");

            listener.handleSessionConnected(event);

            verify(roomQueryService).getByJoinCode(any());
            verify(streamPublisher).publish(eq(RoomStreamKey.BROADCAST), any(BaseEvent.class));
            verify(webSocketMetricService).completeConnection("session-1");
        }

        @Test
        void 방을_가진_인스턴스가_따로_있으면_방을_조회하지_않고_세션을_등록한다() {
            // given
            given(roomOwnership.hasLiveOwner("ABCD")).willReturn(true);
            final SessionConnectedEvent event = eventWith("ABCD:홍길동");

            // when
            listener.handleSessionConnected(event);

            // then
            verify(roomQueryService, never()).getByJoinCode(any());
            verify(streamPublisher).publish(eq(RoomStreamKey.BROADCAST), any(BaseEvent.class));
        }
    }

    @Nested
    class 플레이어_세션_등록 {

        private static final String PRINCIPAL = "ABCD:홍길동";

        @Test
        void 매핑이_남아_있으면_재접속_이벤트를_함께_발행한다() {
            given(sessionManager.hasPlayerKeyInternal(PRINCIPAL)).willReturn(true);

            listener.handleSessionConnected(eventWith(PRINCIPAL));

            verify(streamPublisher).publish(eq(RoomStreamKey.BROADCAST), any(PlayerReconnectedEvent.class));
        }

        @Test
        void 처음_등록하는_플레이어는_재접속으로_보지_않는다() {
            listener.handleSessionConnected(eventWith(PRINCIPAL));

            verify(streamPublisher, never()).publish(eq(RoomStreamKey.BROADCAST), any(PlayerReconnectedEvent.class));
        }

        @Test
        void 재접속_판정을_매핑_등록보다_먼저_한다() {
            final InOrder order = inOrder(sessionManager);

            listener.handleSessionConnected(eventWith(PRINCIPAL));

            // 순서가 뒤집히면 방금 넣은 자기 매핑 때문에 모든 연결이 재접속으로 읽힌다
            order.verify(sessionManager).hasPlayerKeyInternal(PRINCIPAL);
            order.verify(sessionManager).registerPlayerSession(PRINCIPAL, "session-1");
        }
    }

    @Nested
    class Bearer_토큰으로_연결한_경우 {

        @Test
        void user_userId_형식_Principal이면_룸_처리를_건너뛴다() {
            final SessionConnectedEvent event = eventWith("user:4");

            listener.handleSessionConnected(event);

            verify(roomQueryService, never()).getByJoinCode(any());
            verify(streamPublisher, never()).publish(any(StreamKey.class), any(BaseEvent.class));
            verify(webSocketMetricService).completeConnection("session-1");
        }
    }

    @Nested
    class Principal_형식이_올바르지_않은_경우 {

        @Test
        void PlayerKey_형식이_아니면_룸_처리를_건너뛴다() {
            final SessionConnectedEvent event = eventWith("b1c2d3e4-f5a6-7890-abcd-ef1234567890");

            listener.handleSessionConnected(event);

            verify(roomQueryService, never()).getByJoinCode(any());
            verify(streamPublisher, never()).publish(any(StreamKey.class), any(BaseEvent.class));
            verify(webSocketMetricService).completeConnection("session-1");
        }

        @Test
        void Principal이_null이면_룸_처리를_건너뛴다() {
            final MessageHeaders headers = new MessageHeaders(Map.of("simpSessionId", "session-1"));
            final Message<byte[]> message = new GenericMessage<>(new byte[0], headers);
            final SessionConnectedEvent event = new SessionConnectedEvent(this, message, null);

            listener.handleSessionConnected(event);

            verify(roomQueryService, never()).getByJoinCode(any());
            verify(streamPublisher, never()).publish(any(StreamKey.class), any(BaseEvent.class));
            verify(webSocketMetricService).completeConnection("session-1");
        }
    }

    @Nested
    class 룸_조회가_실패한_경우 {

        @Test
        void 세션_등록_이벤트를_발행하지_않고_메트릭만_완료한다() {
            given(roomQueryService.getByJoinCode(any()))
                    .willThrow(new BusinessException(RoomErrorCode.ROOM_NOT_FOUND, "방을 찾을 수 없습니다."));
            final SessionConnectedEvent event = eventWith("ABCD:홍길동");

            listener.handleSessionConnected(event);

            verify(streamPublisher, never()).publish(any(StreamKey.class), any(BaseEvent.class));
            verify(webSocketMetricService).completeConnection("session-1");
        }
    }

    @Nested
    class 인프라_예외가_발생한_경우 {

        @Test
        void 예외가_전파되더라도_메트릭_완료는_반드시_호출된다() {
            willThrow(new RuntimeException("Redis publish 실패"))
                    .given(streamPublisher)
                    .publish(any(RoomStreamKey.class), any(BaseEvent.class));
            final SessionConnectedEvent event = eventWith("ABCD:홍길동");

            assertThatThrownBy(() -> listener.handleSessionConnected(event)).isInstanceOf(RuntimeException.class);

            verify(webSocketMetricService).completeConnection("session-1");
        }
    }
}

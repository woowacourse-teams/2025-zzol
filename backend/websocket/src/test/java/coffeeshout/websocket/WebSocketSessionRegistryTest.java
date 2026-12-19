package coffeeshout.websocket;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

class WebSocketSessionRegistryTest {

    private WebSocketSessionRegistry registry;
    private WebSocketHandler decorated;
    private WebSocketSession session;

    @BeforeEach
    void setUp() {
        registry = new WebSocketSessionRegistry();
        decorated = registry.decorate(mock(WebSocketHandler.class));
        session = mock(WebSocketSession.class);
        given(session.getId()).willReturn("session-1");
    }

    @Test
    void 연결된_세션을_아이디로_닫는다() throws Exception {
        // given
        given(session.isOpen()).willReturn(true);
        decorated.afterConnectionEstablished(session);

        // when
        registry.close("session-1", CloseStatus.SERVICE_RESTARTED);

        // then
        verify(session).close(CloseStatus.SERVICE_RESTARTED);
    }

    @Test
    void 이미_끊긴_세션은_닫지_않는다() throws Exception {
        // given
        decorated.afterConnectionEstablished(session);
        decorated.afterConnectionClosed(session, CloseStatus.NORMAL);

        // when
        registry.close("session-1", CloseStatus.SERVICE_RESTARTED);

        // then
        verify(session, never()).close(CloseStatus.SERVICE_RESTARTED);
    }
}

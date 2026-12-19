package coffeeshout.room.infra.handover;

import coffeeshout.websocket.StompSessionManager;
import coffeeshout.websocket.WebSocketSessionRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

@Component
@RequiredArgsConstructor
public class RoomConnectionCloser {

    private final StompSessionManager stompSessionManager;
    private final WebSocketSessionRegistry webSocketSessionRegistry;

    public void closeAll(String joinCode) {
        for (String sessionId : stompSessionManager.getSessionIdsByJoinCode(joinCode)) {
            webSocketSessionRegistry.close(sessionId, CloseStatus.SERVICE_RESTARTED);
        }
    }
}

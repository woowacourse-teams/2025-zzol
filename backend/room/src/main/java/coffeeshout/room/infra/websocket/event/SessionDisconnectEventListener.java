package coffeeshout.room.infra.websocket.event;

import coffeeshout.global.redis.BaseEvent;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.websocket.StompSessionManager;
import coffeeshout.websocket.SubscriptionInfoService;
import coffeeshout.websocket.event.player.PlayerDisconnectedEvent;
import coffeeshout.websocket.event.user.UserSessionDisconnectedEvent;
import coffeeshout.websocket.metric.WebSocketMetricService;
import coffeeshout.websocket.ratelimit.WebSocketRateLimiter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.event.Level;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

@Slf4j
@Component
@RequiredArgsConstructor
public class SessionDisconnectEventListener {

    private static final String CLIENT_DISCONNECT = "CLIENT_DISCONNECT";

    private final StompSessionManager sessionManager;
    private final StreamPublisher streamPublisher;
    private final SubscriptionInfoService subscriptionInfoService;
    private final WebSocketMetricService webSocketMetricService;
    private final WebSocketRateLimiter webSocketRateLimiter;
    private final ApplicationEventPublisher eventPublisher;

    @EventListener
    public void handleSessionDisconnectEvent(SessionDisconnectEvent event) {
        final String sessionId = event.getSessionId();
        final CloseStatus closeStatus = event.getCloseStatus();

        // 연결을 수립한 세션의 첫 해제에서만 true 다. 중복 이벤트와 프로브 세션을 이 한 번의 호출로 함께 걸러낸다
        final boolean firstDisconnect = webSocketMetricService.recordDisconnection(sessionId, CLIENT_DISCONNECT);

        // STOMP CONNECT 없이 핸드셰이크만 하고 끊는 세션(예: blackbox 프로브)은 DEBUG 로 내린다
        final Level level = firstDisconnect ? Level.INFO : Level.DEBUG;
        log.atLevel(level)
                .log(
                        "세션 연결 해제 감지: sessionId={}, closeStatus={}, reason={}",
                        sessionId,
                        closeStatus,
                        closeStatus.getReason());

        subscriptionInfoService.removeAllSubscriptions(sessionId);
        webSocketRateLimiter.removeSession(sessionId);

        if (!firstDisconnect) {
            return;
        }

        if (sessionManager.hasPlayerKey(sessionId)) {
            final String playerKey = sessionManager.getPlayerKey(sessionId);
            log.info("플레이어 세션 해제 감지: playerKey={}, sessionId={}", playerKey, sessionId);

            if (CloseStatus.SERVICE_RESTARTED.equalsCode(closeStatus)) {
                sessionManager.removeSession(sessionId);
                return;
            }

            final BaseEvent playerDisconnectedEvent =
                    PlayerDisconnectedEvent.create(playerKey, sessionId, "SESSION_DISCONNECT");
            streamPublisher.publish(RoomStreamKey.BROADCAST, playerDisconnectedEvent);
        } else {
            final Long userId = sessionManager.getUserId(sessionId);
            if (userId != null) {
                eventPublisher.publishEvent(new UserSessionDisconnectedEvent(userId, sessionId));
                log.debug("유저 세션 해제 이벤트 발행: userId={}, sessionId={}", userId, sessionId);
            }
            // 플레이어가 아닌 세션은 재접속 유예가 없으므로 여기서 정리한다.
            // 플레이어 세션은 재접속을 알아보려면 매핑이 남아 있어야 해서 지연 삭제 쪽에서 지운다
            sessionManager.removeSession(sessionId);
        }
    }
}

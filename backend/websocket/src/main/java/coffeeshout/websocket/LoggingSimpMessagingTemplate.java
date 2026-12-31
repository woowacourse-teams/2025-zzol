package coffeeshout.websocket;

import coffeeshout.websocket.outbound.OutboundMessage;
import coffeeshout.websocket.outbound.OutboundRelay;
import coffeeshout.websocket.ui.WebSocketResponse;
import io.micrometer.observation.annotation.Observed;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.util.StringUtils;

@Component
@Slf4j
@RequiredArgsConstructor
public class LoggingSimpMessagingTemplate {

    private final SimpMessagingTemplate messagingTemplate;
    private final WsRecoveryService wsRecoveryService;
    private final ObjectProvider<OutboundRelay> outboundRelay;

    // destination 패턴: /topic/room/{joinCode} 또는 /topic/room/{joinCode}/...
    private static final Pattern ROOM_DESTINATION_PATTERN = Pattern.compile("/topic/room/([^/]+)(?:/.*)?");

    @Observed(name = "websocket.send")
    public void convertAndSend(String destination, Object payload) {
        // WebSocketResponse인 경우에만 복구 저장 처리
        if (payload instanceof WebSocketResponse<?> response) {
            String joinCode = extractJoinCode(destination);

            final OutboundRelay relay = outboundRelay.getIfAvailable();
            if (joinCode != null && relay != null) {
                relay.ownerToken(joinCode)
                        .ifPresentOrElse(
                                ownerToken -> sendToRoom(joinCode, destination, response, ownerToken),
                                () -> log.debug(
                                        "소유하지 않은 방의 메시지를 버립니다: joinCode={}, destination={}", joinCode, destination));
                return;
            }
        }

        // 복구 대상이 아닌 경우 그대로 전송
        send(destination, null, payload, false);
    }

    // 방을 잃은 인스턴스의 게임 타이머는 다음 임대 연장까지 계속 돈다. 그 결과가 클라이언트에 가지 않게 여기서 막는다(ADR-0042)
    private void sendToRoom(String joinCode, String destination, WebSocketResponse<?> response, String ownerToken) {
        final String streamId = wsRecoveryService.save(joinCode, destination, response, ownerToken);
        if (WsRecoveryService.NOT_OWNER.equals(streamId)) {
            log.warn("다른 인스턴스가 이어받은 방의 메시지를 버립니다: joinCode={}, destination={}", joinCode, destination);
            return;
        }
        if (streamId == null) {
            log.warn("복구 메시지 저장 실패: joinCode={}, destination={}", joinCode, destination);
            send(destination, null, response, false);
            return;
        }
        send(destination, null, response.withId(streamId), false);
    }

    /**
     * 복구 저장 없이 브로드캐스트한다. 고빈도 게임 델타(예: 지렁이 20Hz)를 복구 스트림에 저장하면
     * 방 공용 버퍼(max-length)를 수십 초 만에 밀어내 다른 토픽의 복구까지 파괴하고, 매 틱 동기 Redis 왕복을
     * 틱 스레드가 지불하게 된다. 재접속 복구가 스냅샷 같은 별도 경로로 보장되는 방 토픽만 쓴다(#1681).
     */
    @Observed(name = "websocket.send.transient")
    public void convertAndSendTransient(String destination, Object payload) {
        send(destination, null, payload, true);
    }

    @Observed(name = "websocket.send.toUser")
    public void convertAndSendToUser(String userName, String destination, Object payload) {
        // 개인 메시지는 복구 대상 제외
        send(destination, userName, payload, false);
    }

    @Observed(name = "websocket.send.error")
    public void convertAndSendError(String userName, String errorMessage) {
        // 에러 메시지는 복구 대상 제외
        send("/queue/errors", userName, WebSocketResponse.error(errorMessage), false);
    }

    @Observed(name = "websocket.send.error.local")
    public void convertAndSendErrorLocally(String userName, String errorMessage) {
        messagingTemplate.convertAndSendToUser(userName, "/queue/errors", WebSocketResponse.error(errorMessage));
    }

    public void deliverLocally(OutboundMessage outbound) {
        final Message<byte[]> message = MessageBuilder.withPayload(outbound.payload())
                .setHeader(MessageHeaders.CONTENT_TYPE, MimeType.valueOf(outbound.contentType()))
                .build();
        if (outbound.user() == null) {
            messagingTemplate.send(outbound.destination(), message);
            return;
        }
        messagingTemplate.send(userDestination(outbound.user(), outbound.destination()), message);
    }

    private void send(String destination, String user, Object payload, boolean transientMessage) {
        final OutboundRelay relay = outboundRelay.getIfAvailable();
        final MessageConverter converter = messagingTemplate.getMessageConverter();
        if (relay == null || converter == null) {
            sendLocally(destination, user, payload);
            return;
        }
        final Message<?> converted = converter.toMessage(payload, null);
        if (converted == null || !(converted.getPayload() instanceof byte[] bytes)) {
            throw new IllegalStateException("WebSocket 메시지를 직렬화하지 못했습니다: destination=" + destination);
        }
        final MimeType contentType = converted.getHeaders().get(MessageHeaders.CONTENT_TYPE, MimeType.class);
        final OutboundMessage outbound = new OutboundMessage(
                destination, user, bytes, contentType == null ? "application/json" : contentType.toString());
        if (transientMessage) {
            relay.relayTransient(extractJoinCode(destination), outbound);
            return;
        }
        relay.relay(outbound);
    }

    private void sendLocally(String destination, String user, Object payload) {
        if (user == null) {
            messagingTemplate.convertAndSend(destination, payload);
            return;
        }
        messagingTemplate.convertAndSendToUser(user, destination, payload);
    }

    private String userDestination(String user, String destination) {
        final String prefix = messagingTemplate.getUserDestinationPrefix();
        final String path = destination.startsWith("/") ? destination : "/" + destination;
        return prefix + StringUtils.replace(user, "/", "%2F") + path;
    }

    /**
     * destination에서 joinCode 추출
     *
     * @param destination 예: "/topic/room/ABC123/gameState"
     * @return joinCode 예: "ABC123", 추출 실패 시 null
     */
    private String extractJoinCode(String destination) {
        Matcher matcher = ROOM_DESTINATION_PATTERN.matcher(destination);
        if (matcher.matches()) {
            return matcher.group(1);
        }
        return null;
    }
}

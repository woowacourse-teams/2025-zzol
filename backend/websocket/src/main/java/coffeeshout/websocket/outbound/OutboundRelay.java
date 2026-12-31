package coffeeshout.websocket.outbound;

import java.util.Optional;

public interface OutboundRelay {

    void relay(OutboundMessage message);

    /**
     * 이 인스턴스가 방을 가졌을 때만 보낸다.
     */
    void relayTransient(String joinCode, OutboundMessage message);

    Optional<String> ownerToken(String joinCode);
}

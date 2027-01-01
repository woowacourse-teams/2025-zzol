package coffeeshout.websocket.outbound;

import java.util.Optional;

public interface OutboundRelay {

    void relay(OutboundMessage message);

    void relayTransient(String joinCode, OutboundMessage message);

    Optional<String> ownerId(String joinCode);
}

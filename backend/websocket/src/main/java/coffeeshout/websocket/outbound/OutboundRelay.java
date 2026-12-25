package coffeeshout.websocket.outbound;

public interface OutboundRelay {

    void relay(OutboundMessage message);

    void relayTransient(OutboundMessage message);
}

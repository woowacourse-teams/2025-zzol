package coffeeshout.websocket.outbound;

public record OutboundMessage(String destination, String user, byte[] payload, String contentType) {}

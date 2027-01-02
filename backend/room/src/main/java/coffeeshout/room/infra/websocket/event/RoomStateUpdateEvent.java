package coffeeshout.room.infra.websocket.event;

/**
 * @param reason "PLAYER_SET_READY_FALSE" 등
 */
public record RoomStateUpdateEvent(String joinCode, String reason) {}

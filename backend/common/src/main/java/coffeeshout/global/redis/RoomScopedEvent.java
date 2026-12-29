package coffeeshout.global.redis;

public interface RoomScopedEvent extends BaseEvent {

    String joinCode();

    default boolean opensRoom() {
        return false;
    }

    default boolean closesRoom() {
        return false;
    }
}

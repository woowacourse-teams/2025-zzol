package coffeeshout.global.redis;

/**
 * 방 하나에 속한 이벤트. 그 방을 소유한 인스턴스만 처리한다(ADR-0041).
 */
public interface RoomScopedEvent extends BaseEvent {

    String joinCode();

    /**
     * 이 이벤트를 처리하면 방이 없어지는지 여부. true면 처리를 마친 뒤 방 소유를 반납한다.
     */
    default boolean closesRoom() {
        return false;
    }
}

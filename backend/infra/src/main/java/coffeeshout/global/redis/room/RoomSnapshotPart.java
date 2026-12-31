package coffeeshout.global.redis.room;

import java.util.Optional;

public interface RoomSnapshotPart<S> {

    String name();

    Class<S> stateType();

    Optional<S> capture(String joinCode);

    void restore(String joinCode, S state);

    void resume(String joinCode);

    void discard(String joinCode);
}

package coffeeshout.room.domain.repository;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.room.domain.RoomStateSnapshot;
import java.util.Optional;

public interface RoomStateSnapshotStore {

    void save(RoomStateSnapshot snapshot);

    Optional<RoomStateSnapshot> find(JoinCode joinCode);

    void delete(JoinCode joinCode);
}

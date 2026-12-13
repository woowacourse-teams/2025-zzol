package coffeeshout.room.domain.repository;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.room.domain.RoomStateSnapshot;
import java.util.Optional;

/**
 * 방 스냅샷을 인스턴스 밖에 보관한다(ADR-0042).
 */
public interface RoomStateSnapshotStore {

    void save(RoomStateSnapshot snapshot);

    Optional<RoomStateSnapshot> find(JoinCode joinCode);

    void delete(JoinCode joinCode);
}

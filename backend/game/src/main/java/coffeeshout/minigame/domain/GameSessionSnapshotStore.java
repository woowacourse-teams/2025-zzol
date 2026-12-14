package coffeeshout.minigame.domain;

import coffeeshout.gamecommon.JoinCode;
import java.util.Optional;

public interface GameSessionSnapshotStore {

    void save(GameSessionSnapshot snapshot);

    Optional<GameSessionSnapshot> find(JoinCode joinCode);

    void delete(JoinCode joinCode);
}

package coffeeshout.fixture;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.minigame.domain.GameSessionSnapshot;
import coffeeshout.minigame.domain.GameSessionSnapshotStore;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 메모리에 스냅샷을 두는 {@link GameSessionSnapshotStore}. Valkey 없이 세션 서비스의 저장 시점을 검증할 때 쓴다.
 */
public class GameSessionSnapshotStoreFake implements GameSessionSnapshotStore {

    private final Map<String, GameSessionSnapshot> snapshots = new HashMap<>();

    @Override
    public void save(GameSessionSnapshot snapshot) {
        snapshots.put(snapshot.joinCode(), snapshot);
    }

    @Override
    public Optional<GameSessionSnapshot> find(JoinCode joinCode) {
        return Optional.ofNullable(snapshots.get(joinCode.getValue()));
    }

    @Override
    public void delete(JoinCode joinCode) {
        snapshots.remove(joinCode.getValue());
    }
}

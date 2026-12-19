package coffeeshout.fixture;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.minigame.domain.GameSessionSnapshot;
import coffeeshout.minigame.domain.GameSessionSnapshotStore;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public class GameSessionSnapshotStoreFake implements GameSessionSnapshotStore {

    private final Map<String, GameSessionSnapshot> snapshots = new HashMap<>();
    private boolean failOnSave = false;
    private boolean failOnDelete = false;

    public void failOnSave() {
        this.failOnSave = true;
    }

    public void failOnDelete() {
        this.failOnDelete = true;
    }

    @Override
    public void save(GameSessionSnapshot snapshot) {
        if (failOnSave) {
            throw new IllegalStateException("스냅샷 저장 실패");
        }
        snapshots.put(snapshot.joinCode(), snapshot);
    }

    @Override
    public Optional<GameSessionSnapshot> find(JoinCode joinCode) {
        return Optional.ofNullable(snapshots.get(joinCode.getValue()));
    }

    @Override
    public void delete(JoinCode joinCode) {
        if (failOnDelete) {
            throw new IllegalStateException("스냅샷 삭제 실패");
        }
        snapshots.remove(joinCode.getValue());
    }
}

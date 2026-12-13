package coffeeshout.minigame.domain;

import coffeeshout.gamecommon.JoinCode;
import java.util.Optional;

/**
 * 게임 세션 스냅샷을 인스턴스 밖에 보관한다(ADR-0042).
 */
public interface GameSessionSnapshotStore {

    void save(GameSessionSnapshot snapshot);

    Optional<GameSessionSnapshot> find(JoinCode joinCode);

    void delete(JoinCode joinCode);
}

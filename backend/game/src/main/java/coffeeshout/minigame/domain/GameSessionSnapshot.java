package coffeeshout.minigame.domain;

import coffeeshout.gamecommon.Gamer;
import java.util.List;

/**
 * 게임 세션을 다시 만들 수 있을 만큼의 상태를 담은 값(ADR-0042).
 *
 * <p>대기 중인 게임은 종류만 담는다. 아직 시작하지 않아 내부 상태가 없다. 끝난 게임은 플레이어별 점수와
 * 순위만 담는다. 게임이 끝난 뒤에는 이 둘만 읽기 때문이다. 진행 중인 게임의 내부 상태는 담지 않는다.
 */
public record GameSessionSnapshot(
        String joinCode,
        GamerState host,
        GameSessionStatus status,
        List<MiniGameType> pendingGames,
        List<CompletedGameState> completedGames) {

    public record GamerState(String name, Long userId, Integer colorIndex) {

        public static GamerState from(Gamer gamer) {
            return new GamerState(gamer.getName(), gamer.getUserId(), gamer.getColorIndex());
        }

        public Gamer toGamer() {
            return Gamer.of(name, userId, colorIndex);
        }
    }

    public record CompletedGameState(MiniGameType type, List<PlayerRecord> records) {}

    public record PlayerRecord(GamerState gamer, long score, int rank) {}
}

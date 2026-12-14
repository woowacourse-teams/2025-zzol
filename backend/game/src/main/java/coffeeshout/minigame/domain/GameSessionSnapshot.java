package coffeeshout.minigame.domain;

import coffeeshout.gamecommon.Gamer;
import java.util.List;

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

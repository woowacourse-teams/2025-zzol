package coffeeshout.minigame.domain;

import coffeeshout.gamecommon.Gamer;
import java.util.List;

public record GameSessionSnapshot(
        String joinCode,
        GamerSnapshot host,
        GameSessionStatus status,
        List<MiniGameType> pendingGames,
        List<CompletedGameSnapshot> completedGames) {

    public record GamerSnapshot(String name, Long userId, Integer colorIndex) {

        public static GamerSnapshot from(Gamer gamer) {
            return new GamerSnapshot(gamer.getName(), gamer.getUserId(), gamer.getColorIndex());
        }

        public Gamer toGamer() {
            return Gamer.of(name, userId, colorIndex);
        }
    }

    public record CompletedGameSnapshot(MiniGameType type, List<PlayerRecord> records) {}

    public record PlayerRecord(GamerSnapshot gamer, long score, int rank) {}
}

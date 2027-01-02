package coffeeshout.minigame.domain;

import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.Playable;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.exception.custom.SystemException;
import coffeeshout.minigame.domain.GameSessionSnapshot.CompletedGameSnapshot;
import coffeeshout.minigame.domain.GameSessionSnapshot.GamerSnapshot;
import coffeeshout.minigame.domain.GameSessionSnapshot.PlayerRecord;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class CompletedGame implements Playable {

    private final MiniGameType type;
    private final MiniGameResult result;
    private final Map<Gamer, MiniGameScore> scores;

    private CompletedGame(MiniGameType type, MiniGameResult result, Map<Gamer, MiniGameScore> scores) {
        this.type = type;
        this.result = result;
        this.scores = scores;
    }

    public static CompletedGame restore(CompletedGameSnapshot snapshot) {
        final Map<Gamer, Integer> ranks = new LinkedHashMap<>();
        final Map<Gamer, MiniGameScore> scores = new LinkedHashMap<>();
        for (PlayerRecord record : snapshot.records()) {
            final Gamer gamer = record.gamer().toGamer();
            ranks.put(gamer, record.rank());
            scores.put(gamer, new CompletedGameScore(record.score()));
        }
        return new CompletedGame(snapshot.type(), new MiniGameResult(ranks), scores);
    }

    public static CompletedGameSnapshot snapshotOf(Playable game) {
        final MiniGameResult result = game.getResult();
        final List<PlayerRecord> records = game.getScores().entrySet().stream()
                .map(entry -> new PlayerRecord(
                        GamerSnapshot.from(entry.getKey()),
                        entry.getValue().getValue(),
                        result.getPlayerRank(entry.getKey())))
                .toList();
        return new CompletedGameSnapshot(game.getMiniGameType(), records);
    }

    @Override
    public MiniGameResult getResult() {
        return result;
    }

    @Override
    public Map<Gamer, MiniGameScore> getScores() {
        return scores;
    }

    @Override
    public MiniGameType getMiniGameType() {
        return type;
    }

    @Override
    public void setUp(List<Gamer> gamers) {
        throw new SystemException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "이미 끝난 게임은 다시 시작할 수 없습니다: " + type);
    }
}

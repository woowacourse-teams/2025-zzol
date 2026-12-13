package coffeeshout.minigame.domain;

import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.Playable;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.exception.custom.SystemException;
import coffeeshout.minigame.domain.GameSessionSnapshot.CompletedGameState;
import coffeeshout.minigame.domain.GameSessionSnapshot.GamerState;
import coffeeshout.minigame.domain.GameSessionSnapshot.PlayerRecord;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 스냅샷에서 복원한 끝난 게임. 점수와 순위만 가지고 있어 다시 진행할 수 없다(ADR-0042).
 */
public class CompletedGame implements Playable {

    private final MiniGameType type;
    private final MiniGameResult result;
    private final Map<Gamer, MiniGameScore> scores;

    private CompletedGame(MiniGameType type, MiniGameResult result, Map<Gamer, MiniGameScore> scores) {
        this.type = type;
        this.result = result;
        this.scores = scores;
    }

    public static CompletedGame restore(CompletedGameState state) {
        final Map<Gamer, Integer> ranks = new LinkedHashMap<>();
        final Map<Gamer, MiniGameScore> scores = new LinkedHashMap<>();
        for (PlayerRecord record : state.records()) {
            final Gamer gamer = record.gamer().toGamer();
            ranks.put(gamer, record.rank());
            scores.put(gamer, new CompletedGameScore(record.score()));
        }
        return new CompletedGame(state.type(), new MiniGameResult(ranks), scores);
    }

    /**
     * 끝난 게임의 점수와 순위를 스냅샷 값으로 옮긴다. 게임 종류와 무관하게 {@link Playable}만 본다.
     */
    public static CompletedGameState toState(Playable game) {
        final MiniGameResult result = game.getResult();
        final List<PlayerRecord> records = game.getScores().entrySet().stream()
                .map(entry -> new PlayerRecord(
                        GamerState.from(entry.getKey()),
                        entry.getValue().getValue(),
                        result.getPlayerRank(entry.getKey())))
                .toList();
        return new CompletedGameState(game.getMiniGameType(), records);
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

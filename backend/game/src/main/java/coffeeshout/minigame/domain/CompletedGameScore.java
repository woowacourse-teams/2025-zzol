package coffeeshout.minigame.domain;

/**
 * 스냅샷에서 복원한 점수. 게임마다 다른 점수 타입 대신 값만 가진다(ADR-0042).
 */
public class CompletedGameScore extends MiniGameScore {

    private final long value;

    public CompletedGameScore(long value) {
        this.value = value;
    }

    @Override
    public long getValue() {
        return value;
    }
}

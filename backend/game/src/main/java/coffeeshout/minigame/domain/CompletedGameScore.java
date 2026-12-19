package coffeeshout.minigame.domain;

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

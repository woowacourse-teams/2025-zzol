package coffeeshout.minigame.infra.persistence;

import static coffeeshout.minigame.domain.MiniGameType.BLOCK_STACKING;

import coffeeshout.minigame.domain.MiniGameType;
import java.util.List;

record ScoreDistribution(MiniGameType type, List<Cutoff> cutoffs, int memberCount, Long average) {

    static final List<MiniGameType> HIGHER_IS_BETTER = List.of(BLOCK_STACKING);

    private static final int MAX_PERCENTILE = 100;

    static ScoreDistribution empty(MiniGameType type) {
        return new ScoreDistribution(type, List.of(), 0, null);
    }

    int percentile(long myBest) {
        final long myKey = HIGHER_IS_BETTER.contains(type) ? -myBest : myBest;
        return cutoffs.stream()
                .filter(cutoff -> myKey <= cutoff.key())
                .mapToInt(Cutoff::percentile)
                .findFirst()
                .orElse(MAX_PERCENTILE);
    }

    record Cutoff(int percentile, long key) {}
}

package coffeeshout.minigame.infra.persistence;

import static coffeeshout.minigame.domain.MiniGameType.BLOCK_STACKING;

import coffeeshout.minigame.domain.MiniGameType;
import java.util.Collection;
import java.util.List;

final class ScoreDistribution {

    private static final int MAX_PERCENTILE = 100;

    private final MiniGameType type;
    private final long[] sortedKeys;
    private final Long average;

    ScoreDistribution(MiniGameType type, Collection<Long> bests, Long average) {
        this.type = type;
        this.sortedKeys = bests.stream().mapToLong(this::toKey).sorted().toArray();
        this.average = average;
    }

    static ScoreDistribution empty(MiniGameType type) {
        return new ScoreDistribution(type, List.of(), null);
    }

    int percentile(long myBest) {
        final int memberCount = Math.max(memberCount(), 1);
        final int percentile = (int) Math.ceil((betterCount(myBest) + 1) * 100.0 / memberCount);
        return Math.min(percentile, MAX_PERCENTILE);
    }

    int memberCount() {
        return sortedKeys.length;
    }

    Long average() {
        return average;
    }

    private int betterCount(long myBest) {
        final long myKey = toKey(myBest);
        int low = 0;
        int high = sortedKeys.length;
        while (low < high) {
            final int middle = (low + high) >>> 1;
            if (sortedKeys[middle] < myKey) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private long toKey(long score) {
        return type == BLOCK_STACKING ? -score : score;
    }
}

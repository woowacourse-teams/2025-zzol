package coffeeshout.room.domain.player;

import coffeeshout.global.exception.custom.BusinessException;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

public class ColorUsage {

    private static final int COLOR_MAX_COUNT = 9;

    private final Random random;
    private final Map<Integer, Boolean> colors;

    public ColorUsage(String joinCode) {
        this.random = new Random(joinCode.hashCode());
        this.colors = new ConcurrentHashMap<>();
        for (int i = 0; i < COLOR_MAX_COUNT; i++) {
            colors.put(i, false);
        }
    }

    public int pickRandomOne() {
        final List<Integer> available = colors.entrySet().stream()
                .filter(entry -> !entry.getValue())
                .map(Map.Entry::getKey)
                .toList();

        if (available.isEmpty()) {
            throw new BusinessException(ColorErrorCode.NO_AVAILABLE_COLOR, "사용가능한 색깔을 찾지 못했습니다.");
        }

        final Integer colorIndex = available.get(random.nextInt(available.size()));
        colors.put(colorIndex, true);
        return colorIndex;
    }

    public void release(int colorIndex) {
        validateColorIndex(colorIndex);
        colors.put(colorIndex, false);
    }

    /**
     * 이미 정해진 색을 사용 중으로 표시한다. 스냅샷에서 복원한 플레이어의 색에 쓴다.
     */
    public void occupy(int colorIndex) {
        validateColorIndex(colorIndex);
        colors.put(colorIndex, true);
    }

    private void validateColorIndex(int colorIndex) {
        if (colorIndex < 0 || colorIndex >= COLOR_MAX_COUNT) {
            throw new BusinessException(ColorErrorCode.INVALID_COLOR_INDEX, "유효하지 않은 색깔 index입니다.");
        }
    }
}

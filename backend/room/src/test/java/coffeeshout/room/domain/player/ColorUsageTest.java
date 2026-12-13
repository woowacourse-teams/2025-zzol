package coffeeshout.room.domain.player;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import coffeeshout.global.exception.custom.BusinessException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class ColorUsageTest {

    private ColorUsage colorUsage;

    @BeforeEach
    void setUp() {
        colorUsage = new ColorUsage("ABC23");
    }

    @Test
    void pickRandomOne은_0부터8사이값을_반환한다() {
        // when
        int colorIndex = colorUsage.pickRandomOne();

        // then
        assertThat(colorIndex).isBetween(0, 8);
    }

    @Test
    void pickRandomOne은_중복된_색깔을_반환하지않는다() {
        // when
        int first = colorUsage.pickRandomOne();
        int second = colorUsage.pickRandomOne();

        // then
        assertThat(first).isNotEqualTo(second);
    }

    @RepeatedTest(10)
    void pickRandomOne을_9번호출하면_모든색깔이_나온다() {
        // given
        Set<Integer> pickedColors = new HashSet<>();

        // when
        for (int i = 0; i < 9; i++) {
            int color = colorUsage.pickRandomOne();
            pickedColors.add(color);
        }

        // then
        assertThat(pickedColors).hasSize(9).containsExactlyInAnyOrder(0, 1, 2, 3, 4, 5, 6, 7, 8);
    }

    @Test
    void 모든색깔을_사용후_pickRandomOne호출시_예외가발생한다() {
        // given
        for (int i = 0; i < 9; i++) {
            colorUsage.pickRandomOne();
        }

        // when & then
        assertThatThrownBy(() -> colorUsage.pickRandomOne())
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("사용가능한 색깔을 찾지 못했습니다");
    }

    @Test
    void release에_음수인덱스_전달시_예외가발생한다() {
        // when & then
        assertThatThrownBy(() -> colorUsage.release(-1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("유효하지 않은 색깔 index입니다");
    }

    @Test
    void release에_9이상인덱스_전달시_예외가발생한다() {
        // when & then
        assertThatThrownBy(() -> colorUsage.release(9))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("유효하지 않은 색깔 index입니다");
    }

    @Test
    void 모든색깔사용후_release호출시_다시_pickRandomOne이_가능하다() {
        // given
        for (int i = 0; i < 9; i++) {
            colorUsage.pickRandomOne();
        }

        // when
        colorUsage.release(3);
        int newColor = colorUsage.pickRandomOne();

        // then
        assertThat(newColor).isEqualTo(3);
    }

    // 스냅샷에서 복원한 플레이어의 색을 다시 주면 한 방에 같은 색이 둘 생긴다(ADR-0042).
    @Test
    void occupy한_색깔은_pickRandomOne이_주지_않는다() {
        // given
        colorUsage.occupy(3);

        // when
        final List<Integer> picked = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            picked.add(colorUsage.pickRandomOne());
        }

        // then
        assertThat(picked).doesNotContain(3).doesNotHaveDuplicates();
    }

    @Test
    void occupy에_범위_밖_인덱스_전달시_예외가발생한다() {
        // when & then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> colorUsage.occupy(-1)).isInstanceOf(BusinessException.class);
            softly.assertThatThrownBy(() -> colorUsage.occupy(9)).isInstanceOf(BusinessException.class);
        });
    }
}

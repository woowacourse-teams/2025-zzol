package coffeeshout.minigame.infra.persistence;

import static coffeeshout.minigame.domain.MiniGameType.BLOCK_STACKING;
import static coffeeshout.minigame.domain.MiniGameType.RACING_GAME;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class ScoreDistributionTest {

    @Test
    void 짧을수록_좋은_게임은_나보다_빠른_회원만_센다() {
        final ScoreDistribution 분포 = new ScoreDistribution(RACING_GAME, List.of(400L, 100L, 300L, 200L), 250L);

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(분포.percentile(100)).isEqualTo(25);
            softly.assertThat(분포.percentile(300)).isEqualTo(75);
        });
    }

    @Test
    void 높을수록_좋은_게임은_나보다_높은_회원만_센다() {
        final ScoreDistribution 분포 = new ScoreDistribution(BLOCK_STACKING, List.of(10L, 40L, 20L, 30L), 25L);

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(분포.percentile(40)).isEqualTo(25);
            softly.assertThat(분포.percentile(20)).isEqualTo(75);
        });
    }

    @Test
    void 동률은_같은_등수로_센다() {
        final ScoreDistribution 분포 = new ScoreDistribution(RACING_GAME, List.of(100L, 200L, 200L, 200L), 175L);

        assertThat(분포.percentile(200)).isEqualTo(50);
    }

    @Test
    void 분포에_아직_없는_내_기록이_꼴찌여도_100을_넘지_않는다() {
        final ScoreDistribution 분포 = new ScoreDistribution(RACING_GAME, List.of(100L, 200L), 150L);

        assertThat(분포.percentile(900)).isEqualTo(100);
    }

    @Test
    void 분포가_비어_있어도_내_상위_퍼센트를_계산한다() {
        assertThat(ScoreDistribution.empty(RACING_GAME).percentile(900)).isEqualTo(100);
    }
}

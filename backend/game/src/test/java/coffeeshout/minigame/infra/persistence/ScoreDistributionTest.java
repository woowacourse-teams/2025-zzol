package coffeeshout.minigame.infra.persistence;

import static coffeeshout.minigame.domain.MiniGameType.BLOCK_STACKING;
import static coffeeshout.minigame.domain.MiniGameType.RACING_GAME;
import static org.assertj.core.api.Assertions.assertThat;

import coffeeshout.minigame.infra.persistence.ScoreDistribution.Cutoff;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class ScoreDistributionTest {

    @Test
    void 내_기록이_들어가는_첫_경계의_퍼센트를_준다() {
        final ScoreDistribution 분포 = new ScoreDistribution(
                RACING_GAME, List.of(new Cutoff(25, 100), new Cutoff(50, 200), new Cutoff(100, 400)), 4, 250L);

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(분포.percentile(100)).as("경계와 같으면 그 퍼센트에 든다").isEqualTo(25);
            softly.assertThat(분포.percentile(101)).isEqualTo(50);
            softly.assertThat(분포.percentile(300)).isEqualTo(100);
        });
    }

    @Test
    void 높을수록_좋은_게임은_부호를_뒤집은_경계와_비교한다() {
        final ScoreDistribution 분포 =
                new ScoreDistribution(BLOCK_STACKING, List.of(new Cutoff(50, -40), new Cutoff(100, -10)), 2, 25L);

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(분포.percentile(41)).isEqualTo(50);
            softly.assertThat(분포.percentile(20)).isEqualTo(100);
        });
    }

    @Test
    void 경계가_같은_값이면_더_높은_등수로_센다() {
        final ScoreDistribution 분포 = new ScoreDistribution(
                RACING_GAME, List.of(new Cutoff(25, 100), new Cutoff(50, 200), new Cutoff(75, 200)), 4, 175L);

        assertThat(분포.percentile(200)).isEqualTo(50);
    }

    @Test
    void 분포에_아직_없는_내_기록이_꼴찌여도_100이다() {
        final ScoreDistribution 분포 =
                new ScoreDistribution(RACING_GAME, List.of(new Cutoff(50, 100), new Cutoff(100, 200)), 2, 150L);

        assertThat(분포.percentile(900)).isEqualTo(100);
    }

    @Test
    void 분포가_비어_있으면_100이다() {
        assertThat(ScoreDistribution.empty(RACING_GAME).percentile(900)).isEqualTo(100);
    }
}

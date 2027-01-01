package coffeeshout.minigame.infra.persistence;

import static coffeeshout.minigame.domain.MiniGameType.BLOCK_STACKING;
import static coffeeshout.minigame.domain.MiniGameType.RACING_GAME;
import static org.assertj.core.api.Assertions.assertThat;

import coffeeshout.GameModuleIntegrationTest;
import coffeeshout.minigame.domain.MiniGameType;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

class ScoreDistributionQueryIntegrationTest extends GameModuleIntegrationTest {

    private static final int 점수_종류 = 80;

    @Autowired
    private ScoreDistributionQuery scoreDistributionQuery;

    @Autowired
    private MiniGameJpaRepository miniGameJpaRepository;

    @Autowired
    private MiniGameResultJpaRepository miniGameResultJpaRepository;

    @ParameterizedTest
    @ValueSource(ints = {1, 7, 100, 333})
    void 경계값으로_구한_상위_퍼센트는_모든_회원과_비교한_값과_같다(int 회원_수) {
        final List<Long> 레이싱 = 회원별_점수(회원_수, 1);
        final List<Long> 블록 = 회원별_점수(회원_수, 2);
        결과_저장(RACING_GAME, 레이싱);
        결과_저장(BLOCK_STACKING, 블록);

        final var 분포 = scoreDistributionQuery.findAll();

        SoftAssertions.assertSoftly(softly -> LongStream.rangeClosed(0, 점수_종류 + 1)
                .forEach(점수 -> {
                    final long 더_빠른_회원 = 레이싱.stream().filter(기록 -> 기록 < 점수).count();
                    final long 더_높은_회원 = 블록.stream().filter(기록 -> 기록 > 점수).count();
                    softly.assertThat(분포.get(RACING_GAME).percentile(점수)).isEqualTo(상위_퍼센트(더_빠른_회원, 회원_수));
                    softly.assertThat(분포.get(BLOCK_STACKING).percentile(점수)).isEqualTo(상위_퍼센트(더_높은_회원, 회원_수));
                }));
        assertThat(분포.get(RACING_GAME).memberCount()).isEqualTo(회원_수);
        assertThat(분포.get(RACING_GAME).cutoffs()).hasSizeLessThanOrEqualTo(100);
    }

    private static int 상위_퍼센트(long 더_잘한_회원, int 회원_수) {
        return (int) Math.min(100, ((더_잘한_회원 + 1) * 100 + 회원_수 - 1) / 회원_수);
    }

    private static List<Long> 회원별_점수(int 회원_수, long seed) {
        return new Random(seed).longs(회원_수, 1, 점수_종류 + 1).boxed().toList();
    }

    private void 결과_저장(MiniGameType type, List<Long> scores) {
        final MiniGameEntity play = miniGameJpaRepository.save(new MiniGameEntity(1L, type));
        IntStream.range(0, scores.size())
                .mapToObj(i -> new MiniGameResultEntity(play, 1L, 1, scores.get(i), i + 1L))
                .forEach(miniGameResultJpaRepository::save);
    }
}

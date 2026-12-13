package coffeeshout.nunchi.ui.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import coffeeshout.gamecommon.Gamer;
import coffeeshout.minigame.domain.CompletedGameScore;
import coffeeshout.minigame.domain.MiniGameResult;
import coffeeshout.minigame.domain.MiniGameScore;
import coffeeshout.nunchi.domain.NunchiScore;
import coffeeshout.nunchi.domain.NunchiTier;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NunchiResultResponseTest {

    private final Gamer 꾹이 = Gamer.guest("꾹이");
    private final Gamer 루키 = Gamer.guest("루키");
    private final Gamer 한스 = Gamer.guest("한스");

    // 스냅샷에서 복원한 점수는 NunchiScore가 아니라 값만 가진 CompletedGameScore다(ADR-0042).
    // 점수 타입에서 계층을 꺼내면 복원한 방의 결과 조회가 캐스팅 오류로 실패한다.
    @Test
    void 스냅샷에서_복원한_점수로도_순위와_계층을_응답한다() {
        // given
        final long epochMillis = 1_800_000_000_000L;
        final Map<Gamer, MiniGameScore> scores = new LinkedHashMap<>();
        scores.put(꾹이, new CompletedGameScore(NunchiScore.solo(epochMillis).getValue()));
        scores.put(루키, new CompletedGameScore(NunchiScore.collision(epochMillis).getValue()));
        scores.put(한스, new CompletedGameScore(NunchiScore.miss().getValue()));
        final MiniGameResult result = new MiniGameResult(Map.of(꾹이, 1, 루키, 2, 한스, 3));

        // when
        final NunchiResultResponse response = NunchiResultResponse.of(result, scores);

        // then
        assertThat(response.results())
                .extracting(
                        NunchiResultResponse.Entry::playerName,
                        NunchiResultResponse.Entry::rank,
                        NunchiResultResponse.Entry::tier)
                .containsExactly(
                        tuple("꾹이", 1, NunchiTier.SOLO),
                        tuple("루키", 2, NunchiTier.COLLISION),
                        tuple("한스", 3, NunchiTier.MISS));
    }
}

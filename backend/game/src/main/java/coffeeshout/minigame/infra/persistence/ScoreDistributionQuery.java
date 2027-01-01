package coffeeshout.minigame.infra.persistence;

import coffeeshout.minigame.domain.MiniGameType;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ScoreDistributionQuery {

    private static final String FIND_CUTOFFS = """
            SELECT mini_game_type,
                   (best_order * 100 + member_count - 1) DIV member_count AS percentile,
                   MAX(best_key) AS cutoff_key,
                   MAX(member_count) AS member_count,
                   SUM(play_count) AS play_count,
                   SUM(score_sum) AS score_sum
              FROM (SELECT member_best.*,
                           ROW_NUMBER() OVER (PARTITION BY mini_game_type ORDER BY best_key) AS best_order,
                           COUNT(*) OVER (PARTITION BY mini_game_type) AS member_count
                      FROM (SELECT mini_game_type,
                                   COUNT(*) AS play_count,
                                   SUM(score) AS score_sum,
                                   IF(mini_game_type IN (:higherIsBetter), -MAX(score), MIN(score)) AS best_key
                              FROM mini_game_result
                             WHERE user_id IS NOT NULL
                               AND mini_game_type IN (:recordTypes)
                               AND (mini_game_type IN (:higherIsBetter) OR score < :finishScoreCeiling)
                             GROUP BY user_id, mini_game_type) member_best) ranked
             GROUP BY mini_game_type, percentile
             ORDER BY mini_game_type, percentile
            """;

    private final JdbcClient jdbcClient;

    Map<MiniGameType, ScoreDistribution> findAll() {
        return jdbcClient
                .sql(FIND_CUTOFFS)
                .param("recordTypes", names(MemberMiniGameRecordQueryAdapter.RECORD_TYPES))
                .param("higherIsBetter", names(ScoreDistribution.HIGHER_IS_BETTER))
                .param("finishScoreCeiling", MemberMiniGameRecordQueryAdapter.FINISH_SCORE_CEILING)
                .query((rs, rowNum) -> new CutoffRow(
                        MiniGameType.valueOf(rs.getString("mini_game_type")),
                        new ScoreDistribution.Cutoff(rs.getInt("percentile"), rs.getLong("cutoff_key")),
                        rs.getInt("member_count"),
                        rs.getLong("play_count"),
                        rs.getLong("score_sum")))
                .list()
                .stream()
                .collect(Collectors.groupingBy(
                        CutoffRow::type,
                        Collectors.collectingAndThen(Collectors.toList(), ScoreDistributionQuery::toDistribution)));
    }

    private static List<String> names(List<MiniGameType> types) {
        return types.stream().map(MiniGameType::name).toList();
    }

    private static ScoreDistribution toDistribution(List<CutoffRow> rows) {
        final CutoffRow first = rows.getFirst();
        final long scoreSum = rows.stream().mapToLong(CutoffRow::scoreSum).sum();
        final long playCount = rows.stream().mapToLong(CutoffRow::playCount).sum();
        return new ScoreDistribution(
                first.type(),
                rows.stream().map(CutoffRow::cutoff).toList(),
                first.memberCount(),
                Math.round((double) scoreSum / playCount));
    }

    private record CutoffRow(
            MiniGameType type, ScoreDistribution.Cutoff cutoff, int memberCount, long playCount, long scoreSum) {}
}

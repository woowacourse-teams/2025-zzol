package coffeeshout.minigame.infra.persistence;

import static coffeeshout.minigame.domain.MiniGameType.BLOCK_STACKING;

import coffeeshout.minigame.domain.MiniGameType;
import com.querydsl.core.Tuple;
import com.querydsl.jpa.impl.JPAQueryFactory;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ScoreDistributionQuery {

    private static final QMiniGameResultEntity RESULT = QMiniGameResultEntity.miniGameResultEntity;

    private final JPAQueryFactory queryFactory;

    Map<MiniGameType, ScoreDistribution> findAll() {
        return queryFactory
                .select(
                        RESULT.miniGameType,
                        RESULT.userId,
                        RESULT.count(),
                        RESULT.score.sumLong(),
                        RESULT.score.min(),
                        RESULT.score.max())
                .from(RESULT)
                .where(RESULT.userId.isNotNull(), MemberMiniGameRecordQueryAdapter.COMPLETED)
                .groupBy(RESULT.userId, RESULT.miniGameType)
                .fetch()
                .stream()
                .collect(Collectors.groupingBy(
                        row -> row.get(RESULT.miniGameType),
                        Collectors.collectingAndThen(Collectors.toList(), ScoreDistributionQuery::toDistribution)));
    }

    private static ScoreDistribution toDistribution(List<Tuple> members) {
        final MiniGameType type = members.getFirst().get(RESULT.miniGameType);
        final List<Long> bests = members.stream().map(row -> best(type, row)).toList();
        return new ScoreDistribution(type, bests, average(members));
    }

    static long best(MiniGameType type, Tuple row) {
        return type == BLOCK_STACKING ? row.get(RESULT.score.max()) : row.get(RESULT.score.min());
    }

    private static long average(List<Tuple> members) {
        long sum = 0;
        long count = 0;
        for (Tuple row : members) {
            sum += row.get(RESULT.score.sumLong());
            count += row.get(RESULT.count());
        }
        return Math.round((double) sum / count);
    }
}

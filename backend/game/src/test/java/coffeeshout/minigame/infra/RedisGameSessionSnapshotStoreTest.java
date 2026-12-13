package coffeeshout.minigame.infra;

import static org.assertj.core.api.Assertions.assertThat;

import coffeeshout.GameModuleServiceTest;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.minigame.domain.GameSessionSnapshot;
import coffeeshout.minigame.domain.GameSessionSnapshot.CompletedGameState;
import coffeeshout.minigame.domain.GameSessionSnapshot.GamerState;
import coffeeshout.minigame.domain.GameSessionSnapshot.PlayerRecord;
import coffeeshout.minigame.domain.GameSessionSnapshotStore;
import coffeeshout.minigame.domain.GameSessionStatus;
import coffeeshout.minigame.domain.MiniGameType;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 게임 세션 스냅샷이 실제 Valkey를 거쳐도 같은 값으로 돌아오는지 검증한다(ADR-0042).
 */
class RedisGameSessionSnapshotStoreTest extends GameModuleServiceTest {

    private static final JoinCode JOIN_CODE = new JoinCode("ABCD");

    @Autowired
    GameSessionSnapshotStore gameSessionSnapshotStore;

    @Autowired
    StringRedisTemplate stringRedisTemplate;

    private GameSessionSnapshot 게임_하나를_끝낸_세션_스냅샷() {
        final GamerState 꾹이 = new GamerState("꾹이", 1L, 3);
        final GamerState 루키 = new GamerState("루키", null, 5);
        return new GameSessionSnapshot(
                JOIN_CODE.getValue(),
                꾹이,
                GameSessionStatus.READY,
                List.of(MiniGameType.RACING_GAME, MiniGameType.LADDER_GAME),
                List.of(new CompletedGameState(
                        MiniGameType.CARD_GAME, List.of(new PlayerRecord(꾹이, 20, 1), new PlayerRecord(루키, -10, 2)))));
    }

    @Test
    void 저장한_스냅샷을_같은_값으로_읽는다() {
        // given
        final GameSessionSnapshot snapshot = 게임_하나를_끝낸_세션_스냅샷();

        // when
        gameSessionSnapshotStore.save(snapshot);

        // then
        assertThat(gameSessionSnapshotStore.find(JOIN_CODE)).contains(snapshot);
    }

    @Test
    void 삭제한_스냅샷은_읽히지_않는다() {
        // given
        gameSessionSnapshotStore.save(게임_하나를_끝낸_세션_스냅샷());

        // when
        gameSessionSnapshotStore.delete(JOIN_CODE);

        // then
        assertThat(gameSessionSnapshotStore.find(JOIN_CODE)).isEmpty();
    }

    // 삭제를 놓친 스냅샷이 Valkey에 영원히 남지 않게 한다.
    @Test
    void 스냅샷에는_만료_시간이_걸린다() {
        // when
        gameSessionSnapshotStore.save(게임_하나를_끝낸_세션_스냅샷());

        // then
        assertThat(stringRedisTemplate.getExpire("gamesession:snapshot:" + JOIN_CODE.getValue()))
                .isPositive();
    }
}

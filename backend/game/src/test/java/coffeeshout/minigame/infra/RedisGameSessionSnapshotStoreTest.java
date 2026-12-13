package coffeeshout.minigame.infra;

import static coffeeshout.support.ExceptionAssertions.assertCoffeeShoutException;
import static org.assertj.core.api.Assertions.assertThat;

import coffeeshout.GameModuleServiceTest;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.minigame.domain.GameSessionSnapshot;
import coffeeshout.minigame.domain.GameSessionSnapshot.CompletedGameState;
import coffeeshout.minigame.domain.GameSessionSnapshot.GamerState;
import coffeeshout.minigame.domain.GameSessionSnapshot.PlayerRecord;
import coffeeshout.minigame.domain.GameSessionSnapshotStore;
import coffeeshout.minigame.domain.GameSessionStatus;
import coffeeshout.minigame.domain.MiniGameType;
import java.time.Duration;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 게임 세션 스냅샷이 실제 Valkey를 거쳐도 같은 값으로 돌아오는지 검증한다(ADR-0042).
 */
class RedisGameSessionSnapshotStoreTest extends GameModuleServiceTest {

    private static final JoinCode JOIN_CODE = new JoinCode("ABCD");
    private static final String KEY = "gamesession:snapshot:" + JOIN_CODE.getValue();

    @Autowired
    GameSessionSnapshotStore gameSessionSnapshotStore;

    @Autowired
    StringRedisTemplate stringRedisTemplate;

    @Value("${room.removalDelay}")
    Duration removalDelay;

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
    void 스냅샷은_방의_최대_수명_뒤에_만료된다() {
        // when
        gameSessionSnapshotStore.save(게임_하나를_끝낸_세션_스냅샷());

        // then
        assertThat(stringRedisTemplate.getExpire(KEY))
                .isBetween(removalDelay.toSeconds() - 10, removalDelay.toSeconds());
    }

    // 배포 중에는 새 버전이 쓴 스냅샷을 이전 버전이, 이전 버전이 쓴 스냅샷을 새 버전이 읽는다.
    @Test
    void 모르는_필드가_있는_스냅샷도_읽는다() {
        // given
        stringRedisTemplate.opsForValue().set(KEY, """
                        {"joinCode":"ABCD","host":{"name":"꾹이","userId":1,"colorIndex":3,"added":"x"},
                         "status":"READY","pendingGames":["RACING_GAME"],"completedGames":[],"addedLater":true}
                        """);

        // when
        final GameSessionSnapshot snapshot =
                gameSessionSnapshotStore.find(JOIN_CODE).orElseThrow();

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(snapshot.host()).isEqualTo(new GamerState("꾹이", 1L, 3));
            softly.assertThat(snapshot.pendingGames()).containsExactly(MiniGameType.RACING_GAME);
        });
    }

    @Test
    void 읽을_수_없는_스냅샷은_예외로_알린다() {
        // given
        stringRedisTemplate.opsForValue().set(KEY, "json이 아닌 값");

        // when & then
        assertCoffeeShoutException(
                () -> gameSessionSnapshotStore.find(JOIN_CODE), GlobalErrorCode.INTERNAL_SERVER_ERROR);
    }
}

package coffeeshout.minigame.event;

import static coffeeshout.support.ExceptionAssertions.assertCoffeeShoutException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import coffeeshout.GameModuleIntegrationTest;
import coffeeshout.fixture.GamerFixture;
import coffeeshout.fixture.StubPlayable;
import coffeeshout.fixture.TestDataHelper;
import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.redis.RoomOwnerKey;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.minigame.application.MiniGamePersistenceService;
import coffeeshout.minigame.domain.CompletedGameScore;
import coffeeshout.minigame.domain.MiniGameScore;
import coffeeshout.minigame.domain.MiniGameType;
import coffeeshout.minigame.event.dto.MiniGameFinishedEvent;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 저장 여부는 {@code @EventListener}의 condition이 정하므로 실제 발행 경로로 확인한다. 미니게임 엔티티가 없는 방이라
 * 리스너가 실행되면 예외가 발행자까지 올라온다. 실제 게임을 끝까지 진행해 저장하는 경로는 게임별 통합 테스트가 확인한다.
 */
class MiniGameResultSaveEventListenerIntegrationTest extends GameModuleIntegrationTest {

    private static final JoinCode JOIN_CODE = new JoinCode("SAV3");

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private TestDataHelper testDataHelper;

    @Autowired
    private MiniGameResultSaveEventListener listener;

    @Autowired
    private GameSessionService gameSessionService;

    @Autowired
    private MiniGamePersistenceService miniGamePersistenceService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private List<Gamer> gamers;
    private MiniGameFinishedEvent event;

    @BeforeEach
    void setUp() {
        gamers = GamerFixture.꾹이_루키_엠제이_한스();
        testDataHelper.게임_시작_준비된_방_생성(JOIN_CODE, gamers);
        event = new MiniGameFinishedEvent(JOIN_CODE.getValue(), MiniGameType.CARD_GAME.name(), 순위(gamers), 1);
    }

    @Test
    void 방을_가진_인스턴스의_게임_결과는_저장을_시도한다() {
        assertCoffeeShoutException(() -> eventPublisher.publishEvent(event), GlobalErrorCode.INTERNAL_SERVER_ERROR);
    }

    @Test
    void 이벤트_ID가_달라도_같은_방의_같은_게임은_결과를_한_번만_저장한다() {
        // given
        게임을_시작한다();

        // when
        listener.handle(event);
        listener.handle(다시_끝난_게임());

        // then
        assertThat(저장된_결과_수()).isEqualTo(gamers.size());
    }

    @Test
    void 완료_표시가_사라져도_이미_저장한_게임의_결과는_다시_저장하지_않는다() {
        // given
        게임을_시작한다();
        listener.handle(event);
        stringRedisTemplate.delete("minigame:result:done:" + JOIN_CODE.getValue() + ":CARD_GAME");

        // when
        listener.handle(다시_끝난_게임());

        // then
        assertThat(저장된_결과_수()).isEqualTo(gamers.size());
    }

    @Test
    void 방을_잃은_인스턴스의_게임_결과는_저장하지도_처리_완료로_남기지도_않는다() {
        // given
        stringRedisTemplate.opsForHash().put(RoomOwnerKey.VALUE, JOIN_CODE.getValue(), "http://10.0.0.2:8080#99");

        // when & then
        SoftAssertions.assertSoftly(softly -> {
            softly.check(() ->
                    assertThatCode(() -> eventPublisher.publishEvent(event)).doesNotThrowAnyException());
            softly.assertThat(stringRedisTemplate.hasKey("minigame:result:done:" + JOIN_CODE.getValue() + ":CARD_GAME"))
                    .isFalse();
        });
    }

    private void 게임을_시작한다() {
        gameSessionService.deleteSession(JOIN_CODE);
        gameSessionService.initSession(JOIN_CODE, gamers.getFirst());
        gameSessionService
                .getSession(JOIN_CODE)
                .replaceGames(gamers.getFirst(), List.of(new StubPlayable(MiniGameType.CARD_GAME, 점수())));
        gameSessionService.startGame(JOIN_CODE, gamers.getFirst(), gamers);
        miniGamePersistenceService.saveGameEntities(
                new GameStartReadyEvent("evt-start", JOIN_CODE.getValue(), "꾹이", gamers), MiniGameType.CARD_GAME);
    }

    private MiniGameFinishedEvent 다시_끝난_게임() {
        return new MiniGameFinishedEvent(JOIN_CODE.getValue(), MiniGameType.CARD_GAME.name(), 순위(gamers), 1);
    }

    private int 저장된_결과_수() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM mini_game_result", Integer.class);
    }

    private Map<Gamer, MiniGameScore> 점수() {
        return IntStream.range(0, gamers.size())
                .boxed()
                .collect(Collectors.toMap(gamers::get, index -> new CompletedGameScore(index)));
    }

    private Map<String, Integer> 순위(List<Gamer> gamers) {
        return IntStream.range(0, gamers.size())
                .boxed()
                .collect(Collectors.toMap(index -> gamers.get(index).getName(), index -> index + 1));
    }
}

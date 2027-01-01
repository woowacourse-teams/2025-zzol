package coffeeshout.game.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.RETURNS_MOCKS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import coffeeshout.cardgame.application.CardGameFactory;
import coffeeshout.fixture.GamerFixture;
import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.minigame.domain.GameSession;
import coffeeshout.minigame.domain.GameSessionStatus;
import coffeeshout.minigame.domain.MiniGameType;
import coffeeshout.minigame.event.dto.MiniGameSelectEvent;
import coffeeshout.minigame.infra.MemoryGameSessionRepository;
import coffeeshout.wormgame.application.WormGameFactory;
import coffeeshout.wormgame.application.WormGameService;
import coffeeshout.wormgame.config.WormGameTimingProperties;
import coffeeshout.wormgame.domain.WormGame;
import coffeeshout.wormgame.domain.WormGameState;
import coffeeshout.wormgame.fixture.WormGameRulesFixture;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.TaskScheduler;

class GameSessionSnapshotPartTest {

    private static final JoinCode JOIN_CODE = new JoinCode("A4BX");
    private static final String CODE = JOIN_CODE.getValue();

    private final TaskScheduler taskScheduler = mock(TaskScheduler.class, RETURNS_MOCKS);
    private final List<Gamer> gamers = GamerFixture.꾹이_루키_엠제이_한스();
    private final Gamer host = gamers.getFirst();

    private GameSessionService gameSessionService;
    private GameSessionSnapshotPart part;
    final WormGameFactory wormGameFactory = new WormGameFactory(WormGameRulesFixture.defaultProperties());

    @BeforeEach
    void setUp() {
        gameSessionService = new GameSessionService(
                new MemoryGameSessionRepository(), List.of(new CardGameFactory(), wormGameFactory));
        final WormGameTimingProperties timing = new WormGameTimingProperties(
                Duration.ofMillis(1),
                Duration.ofMillis(1),
                Duration.ofMillis(1),
                Duration.ofSeconds(10),
                Duration.ofSeconds(2));
        part = new GameSessionSnapshotPart(
                gameSessionService,
                new WormGameService(
                        gameSessionService,
                        taskScheduler,
                        mock(ApplicationEventPublisher.class),
                        timing,
                        WormGameRulesFixture.defaultProperties()),
                wormGameFactory);
        gameSessionService.initSession(JOIN_CODE, host);
    }

    @Nested
    class 저장할_때 {

        @Test
        void 메모리에_없는_세션은_저장하지_않는다() {
            assertThat(part.capture("ZZZZ")).isEmpty();
        }

        @Test
        void 지렁이가_아닌_게임이_진행_중이면_저장하지_않는다() {
            // given
            게임을_시작한다(MiniGameType.CARD_GAME, MiniGameType.WORM_GAME);

            // when & then
            assertThat(part.capture(CODE)).isEmpty();
        }

        @ParameterizedTest
        @EnumSource(names = {"DESCRIPTION", "PREPARE"})
        void 지렁이_게임이_아직_플레이를_시작하지_않았으면_저장하지_않는다(WormGameState state) {
            // given
            지렁이_게임을_시작한다().updateState(state);

            // when & then
            assertThat(part.capture(CODE)).isEmpty();
        }
    }

    @Nested
    class 되살릴_때 {

        @Test
        void 게임_사이의_세션은_JSON을_거쳐도_원래와_같고_타이머를_걸지_않는다() throws JsonProcessingException {
            // given
            게임을_시작한다(MiniGameType.WORM_GAME, MiniGameType.CARD_GAME);
            gameSessionService.finishGame(JOIN_CODE);
            final GameSnapshot captured = part.capture(CODE).orElseThrow();
            part.discard(CODE);

            // when
            part.restore(CODE, JSON으로_저장했다_읽는다(captured));
            part.resume(CODE);

            // then
            final GameSession restored = gameSessionService.getSession(JOIN_CODE);
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(captured.wormGame()).isNull();
                softly.assertThat(part.capture(CODE)).contains(captured);
                softly.assertThat(restored.getStatus()).isEqualTo(GameSessionStatus.READY);
                softly.assertThat(restored.getCompletedTypes()).containsExactly(MiniGameType.WORM_GAME);
                softly.assertThat(restored.getSelectedTypes()).containsExactly(MiniGameType.CARD_GAME);
            });
            verifyNoInteractions(taskScheduler);
        }

        @Test
        void 진행_중인_지렁이_게임은_JSON을_거쳐도_저장한_틱의_상태로_이어진다() throws JsonProcessingException {
            // given
            final WormGame game = 지렁이_게임을_시작한다();
            game.updateState(WormGameState.PLAYING);
            game.steer(host.getName(), 1.0, 7);
            for (int i = 0; i < 20; i++) {
                game.tick();
            }
            final GameSnapshot captured = part.capture(CODE).orElseThrow();
            part.discard(CODE);

            // when
            part.restore(CODE, JSON으로_저장했다_읽는다(captured));

            // then
            assertThat(part.capture(CODE)).contains(captured);
            assertThat(gameSessionService.getSession(JOIN_CODE).getLastStartedGame())
                    .isNotSameAs(game)
                    .isInstanceOfSatisfying(
                            WormGame.class,
                            restored -> assertThat(restored.toSnapshot()).isEqualTo(game.toSnapshot()));
            verifyNoInteractions(taskScheduler);

            // when
            part.resume(CODE);

            // then
            then(taskScheduler)
                    .should()
                    .scheduleAtFixedRate(any(Runnable.class), any(Instant.class), any(Duration.class));
        }

        @Test
        void 남아_있던_세션은_스냅샷의_세션으로_바뀐다() {
            // given
            final GameSnapshot captured = part.capture(CODE).orElseThrow();
            게임을_시작한다(MiniGameType.CARD_GAME);

            // when
            part.restore(CODE, captured);

            // then
            assertThat(gameSessionService.getSession(JOIN_CODE).getStatus()).isEqualTo(GameSessionStatus.READY);
        }

        @Test
        void 버리면_메모리에서_사라지고_없는_방을_버려도_오류가_나지_않는다() {
            // when
            part.discard(CODE);
            part.discard(CODE);

            // then
            assertThat(gameSessionService.existsByJoinCode(JOIN_CODE)).isFalse();
        }
    }

    private WormGame 지렁이_게임을_시작한다() {
        게임을_시작한다(MiniGameType.WORM_GAME);
        return (WormGame) gameSessionService.getSession(JOIN_CODE).getLastStartedGame();
    }

    private void 게임을_시작한다(MiniGameType... types) {
        gameSessionService.updateGames(new MiniGameSelectEvent(CODE, host.getName(), List.of(types)));
        gameSessionService.startGame(JOIN_CODE, host, gamers);
    }

    private GameSnapshot JSON으로_저장했다_읽는다(GameSnapshot state) throws JsonProcessingException {
        final ObjectMapper objectMapper = new ObjectMapper();
        return objectMapper.readValue(objectMapper.writeValueAsString(state), part.stateType());
    }
}

package coffeeshout.minigame.domain;

import static coffeeshout.support.ExceptionAssertions.assertCoffeeShoutException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import coffeeshout.fixture.StubPlayable;
import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.Playable;
import coffeeshout.global.exception.GlobalErrorCode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class GameSessionTest {

    private static final JoinCode JOIN_CODE = new JoinCode("ABCD");
    private static final Gamer HOST = Gamer.guest("호스트");
    private static final Gamer GUEST = Gamer.guest("게스트");

    private GameSession session;

    @BeforeEach
    void setUp() {
        session = new GameSession(JOIN_CODE, HOST);
    }

    private Playable game(MiniGameType type) {
        return new StubPlayable(type);
    }

    @Nested
    @DisplayName("게임 목록 교체(replaceGames)")
    class ReplaceGames {

        @Test
        @DisplayName("호스트가 교체하면 대기열이 갱신된다")
        void 호스트가_교체하면_대기열이_갱신된다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME), game(MiniGameType.RACING_GAME)));

            assertThat(session.getSelectedTypes()).containsExactly(MiniGameType.CARD_GAME, MiniGameType.RACING_GAME);
        }

        @Test
        @DisplayName("호스트가 아니면 NOT_HOST 예외가 발생한다")
        void 호스트가_아니면_NOT_HOST_예외가_발생한다() {
            assertCoffeeShoutException(
                    () -> session.replaceGames(GUEST, List.of(game(MiniGameType.CARD_GAME))),
                    GameSessionErrorCode.NOT_HOST);
        }

        @Test
        @DisplayName("이름이 같으면 userId가 달라도 호스트로 인정한다")
        void 이름이_같으면_userId가_달라도_호스트로_인정한다() {
            final Gamer sameNameLoggedIn = Gamer.loggedIn("호스트", 999L);

            session.replaceGames(sameNameLoggedIn, List.of(game(MiniGameType.CARD_GAME)));

            assertThat(session.getSelectedTypes()).containsExactly(MiniGameType.CARD_GAME);
        }

        @Test
        @DisplayName("동일 게임 타입을 중복 선택하면 DUPLICATE_GAME 예외가 발생한다")
        void 동일_게임_타입_중복이면_DUPLICATE_GAME_예외가_발생한다() {
            assertCoffeeShoutException(
                    () -> session.replaceGames(
                            HOST, List.of(game(MiniGameType.CARD_GAME), game(MiniGameType.CARD_GAME))),
                    GameSessionErrorCode.DUPLICATE_GAME);
        }

        @Test
        @DisplayName("게임 5개는 허용된다(경계값)")
        void 게임_5개는_허용된다() {
            final List<Playable> fiveGames = List.of(
                    game(MiniGameType.CARD_GAME),
                    game(MiniGameType.RACING_GAME),
                    game(MiniGameType.SPEED_TOUCH),
                    game(MiniGameType.BLIND_TIMER),
                    game(MiniGameType.BLOCK_STACKING));

            session.replaceGames(HOST, fiveGames);

            assertThat(session.roundCount()).isEqualTo(5);
        }

        @Test
        @DisplayName("게임 6개를 선택하면 TOO_MANY_GAMES 예외가 발생한다(경계값)")
        void 게임_6개를_선택하면_TOO_MANY_GAMES_예외가_발생한다() {
            final List<Playable> sixGames = List.of(
                    game(MiniGameType.CARD_GAME),
                    game(MiniGameType.RACING_GAME),
                    game(MiniGameType.SPEED_TOUCH),
                    game(MiniGameType.BLIND_TIMER),
                    game(MiniGameType.BLOCK_STACKING),
                    game(MiniGameType.LADDER_GAME));

            assertCoffeeShoutException(() -> session.replaceGames(HOST, sixGames), GameSessionErrorCode.TOO_MANY_GAMES);
        }

        @Test
        @DisplayName("게임 진행 중(PLAYING)에는 교체할 수 없어 GAME_IN_PROGRESS 예외가 발생한다")
        void 게임_진행_중에는_GAME_IN_PROGRESS_예외가_발생한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));

            assertCoffeeShoutException(
                    () -> session.replaceGames(HOST, List.of(game(MiniGameType.RACING_GAME))),
                    GameSessionErrorCode.GAME_IN_PROGRESS);
        }
    }

    @Nested
    @DisplayName("게임 시작(startNextGame)")
    class StartNextGame {

        @Test
        @DisplayName("READY에서 시작하면 PLAYING으로 전이하고 시작 게임을 반환한다")
        void READY에서_시작하면_PLAYING으로_전이한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));

            final Playable started = session.startNextGame(HOST, List.of(HOST, GUEST));

            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(session.getStatus()).isEqualTo(GameSessionStatus.PLAYING);
                softly.assertThat(started.getMiniGameType()).isEqualTo(MiniGameType.CARD_GAME);
            });
        }

        @Test
        @DisplayName("전달한 플레이어 목록으로 setUp이 호출된다")
        void 전달한_플레이어_목록으로_setUp이_호출된다() {
            final StubPlayable card = new StubPlayable(MiniGameType.CARD_GAME);
            session.replaceGames(HOST, List.of(card));
            final List<Gamer> gamers = List.of(HOST, GUEST);

            session.startNextGame(HOST, gamers);

            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(card.isSetUpCalled()).isTrue();
                softly.assertThat(card.getSetUpGamers()).isEqualTo(gamers);
            });
        }

        @Test
        @DisplayName("시작한 게임은 완료 목록으로 이동해 findCompletedGame으로 조회된다")
        void 시작한_게임은_완료_목록으로_이동한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));

            session.startNextGame(HOST, List.of(HOST, GUEST));

            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(session.getSelectedTypes()).isEmpty();
                softly.assertThat(session.findCompletedGame(MiniGameType.CARD_GAME)
                                .getMiniGameType())
                        .isEqualTo(MiniGameType.CARD_GAME);
            });
        }

        @Test
        @DisplayName("호스트가 아니면 NOT_HOST 예외가 발생한다")
        void 호스트가_아니면_NOT_HOST_예외가_발생한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));

            assertCoffeeShoutException(
                    () -> session.startNextGame(GUEST, List.of(HOST, GUEST)), GameSessionErrorCode.NOT_HOST);
        }

        @Test
        @DisplayName("대기 게임이 없으면 NO_PENDING_GAMES 예외가 발생한다")
        void 대기_게임이_없으면_NO_PENDING_GAMES_예외가_발생한다() {
            assertCoffeeShoutException(
                    () -> session.startNextGame(HOST, List.of(HOST, GUEST)), GameSessionErrorCode.NO_PENDING_GAMES);
        }
    }

    @Nested
    @DisplayName("게임 종료(finishCurrentGame)")
    class FinishCurrentGame {

        @Test
        @DisplayName("대기열이 남아 있으면 READY로 복귀한다")
        void 대기열이_남아_있으면_READY로_복귀한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME), game(MiniGameType.RACING_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));

            session.finishCurrentGame();

            assertThat(session.getStatus()).isEqualTo(GameSessionStatus.READY);
        }

        @Test
        @DisplayName("대기열이 소진되면 DONE으로 전이한다")
        void 대기열이_소진되면_DONE으로_전이한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));

            session.finishCurrentGame();

            assertThat(session.getStatus()).isEqualTo(GameSessionStatus.DONE);
        }
    }

    @Nested
    @DisplayName("완료 게임 조회(findCompletedGame)")
    class FindCompletedGame {

        @Test
        @DisplayName("완료 목록에 없는 타입을 조회하면 GAME_NOT_FOUND 예외가 발생한다")
        void 완료_목록에_없는_타입을_조회하면_GAME_NOT_FOUND_예외가_발생한다() {
            assertCoffeeShoutException(
                    () -> session.findCompletedGame(MiniGameType.LADDER_GAME), GameSessionErrorCode.GAME_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("시작된 게임 타입 목록(getCompletedTypes)")
    class GetCompletedTypes {

        @Test
        @DisplayName("아무 게임도 시작하지 않으면 빈 목록을 반환한다")
        void 아무_게임도_시작하지_않으면_빈_목록을_반환한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));

            assertThat(session.getCompletedTypes()).isEmpty();
        }

        @Test
        @DisplayName("진행 중인 게임도 시작된 목록에 포함된다")
        void 진행_중인_게임도_포함된다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME), game(MiniGameType.RACING_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));

            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(session.getStatus()).isEqualTo(GameSessionStatus.PLAYING);
                softly.assertThat(session.getCompletedTypes()).containsExactly(MiniGameType.CARD_GAME);
            });
        }

        @Test
        @DisplayName("게임을 시작할 때마다 시작 순서대로 누적된다")
        void 시작_순서대로_누적된다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME), game(MiniGameType.RACING_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));
            session.finishCurrentGame();
            session.startNextGame(HOST, List.of(HOST, GUEST));

            assertThat(session.getCompletedTypes()).containsExactly(MiniGameType.CARD_GAME, MiniGameType.RACING_GAME);
        }
    }

    @Nested
    @DisplayName("첫 게임 시작 여부(isFirstGameStarted)")
    class IsFirstGameStarted {

        @Test
        @DisplayName("게임 시작 전에는 false를 반환한다")
        void 게임_시작_전에는_false를_반환한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));

            assertThat(session.isFirstGameStarted()).isFalse();
        }

        @Test
        @DisplayName("첫 게임을 시작한 직후에는 true를 반환한다")
        void 첫_게임_시작_직후에는_true를_반환한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME), game(MiniGameType.RACING_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));

            assertThat(session.isFirstGameStarted()).isTrue();
        }

        @Test
        @DisplayName("두 번째 게임을 시작하면 false를 반환한다")
        void 두_번째_게임을_시작하면_false를_반환한다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME), game(MiniGameType.RACING_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));
            session.finishCurrentGame();
            session.startNextGame(HOST, List.of(HOST, GUEST));

            assertThat(session.isFirstGameStarted()).isFalse();
        }
    }

    @Nested
    @DisplayName("라운드 수 불변식(roundCount)")
    class RoundCount {

        @Test
        @DisplayName("선택한 게임 총수는 전부 완료될 때까지 매 단계 일정하게 유지된다")
        void 선택한_게임_총수는_매_단계_일정하게_유지된다() {
            final int selectedCount = 3;
            session.replaceGames(
                    HOST,
                    List.of(
                            game(MiniGameType.CARD_GAME),
                            game(MiniGameType.RACING_GAME),
                            game(MiniGameType.SPEED_TOUCH)));

            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(session.roundCount()).as("선택 직후").isEqualTo(selectedCount);

            // 1라운드
            session.startNextGame(HOST, List.of(HOST, GUEST));
            softly.assertThat(session.roundCount()).as("1게임 시작 후").isEqualTo(selectedCount);
            session.finishCurrentGame();
            softly.assertThat(session.roundCount()).as("1게임 종료 후").isEqualTo(selectedCount);
            softly.assertThat(session.getStatus()).as("1게임 종료 후 상태").isEqualTo(GameSessionStatus.READY);

            // 2라운드
            session.startNextGame(HOST, List.of(HOST, GUEST));
            softly.assertThat(session.roundCount()).as("2게임 시작 후").isEqualTo(selectedCount);
            session.finishCurrentGame();
            softly.assertThat(session.roundCount()).as("2게임 종료 후").isEqualTo(selectedCount);

            // 3라운드 (마지막)
            session.startNextGame(HOST, List.of(HOST, GUEST));
            softly.assertThat(session.roundCount()).as("3게임 시작 후").isEqualTo(selectedCount);
            session.finishCurrentGame();
            softly.assertThat(session.roundCount()).as("3게임 종료 후").isEqualTo(selectedCount);
            softly.assertThat(session.getStatus()).as("전부 종료 후 상태").isEqualTo(GameSessionStatus.DONE);

            softly.assertAll();
        }
    }

    @Nested
    @DisplayName("호스트 승계(updateHost)")
    class UpdateHost {

        @Test
        @DisplayName("host가 새 Gamer로 교체된다")
        void host가_새_Gamer로_교체된다() {
            final Gamer newHost = Gamer.guest("새호스트");

            session.updateHost(newHost);

            assertThat(session.getHost()).isEqualTo(newHost);
        }

        @Test
        @DisplayName("갱신 후 새 호스트는 호스트 검증을 통과하고 기존 호스트는 NOT_HOST로 거부된다")
        void 갱신_후_새_호스트가_검증을_통과하고_기존_호스트는_거부된다() {
            final Gamer newHost = Gamer.guest("새호스트");

            session.updateHost(newHost);

            // 새 호스트는 통과
            session.replaceGames(newHost, List.of(game(MiniGameType.CARD_GAME)));
            assertThat(session.getSelectedTypes()).containsExactly(MiniGameType.CARD_GAME);
            // 기존 호스트는 거부
            assertCoffeeShoutException(
                    () -> session.replaceGames(HOST, List.of(game(MiniGameType.RACING_GAME))),
                    GameSessionErrorCode.NOT_HOST);
        }

        @Test
        @DisplayName("게임 진행 중(PLAYING)에도 호스트를 교체할 수 있다")
        void 게임_진행_중에도_호스트를_교체할_수_있다() {
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));
            final Gamer newHost = Gamer.guest("새호스트");

            session.updateHost(newHost);

            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(session.getStatus()).isEqualTo(GameSessionStatus.PLAYING);
                softly.assertThat(session.getHost()).isEqualTo(newHost);
            });
        }
    }

    @Nested
    class 스냅샷으로_복원할_때 {

        private final Gamer 꾹이 = Gamer.of("꾹이", 1L, 3);
        private final Gamer 루키 = Gamer.of("루키", null, 5);

        private GameSession 게임_하나를_끝낸_세션() {
            final Map<Gamer, MiniGameScore> scores = new LinkedHashMap<>();
            scores.put(꾹이, new CompletedGameScore(20));
            scores.put(루키, new CompletedGameScore(-10));
            session.replaceGames(
                    HOST, List.of(new StubPlayable(MiniGameType.CARD_GAME, scores), game(MiniGameType.RACING_GAME)));
            session.startNextGame(HOST, List.of(꾹이, 루키));
            session.finishCurrentGame();
            return session;
        }

        private GameSession 복원한다(GameSession original) {
            return GameSession.restore(original.toSnapshot(), StubPlayable::new, null);
        }

        @Test
        void 호스트와_상태와_게임_대기열이_원래와_같다() {
            // given
            final GameSession original = 게임_하나를_끝낸_세션();

            // when
            final GameSession restored = 복원한다(original);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(restored.getJoinCode()).isEqualTo(JOIN_CODE);
                softly.assertThat(restored.getHost()).isEqualTo(HOST);
                softly.assertThat(restored.getStatus()).isEqualTo(GameSessionStatus.READY);
                softly.assertThat(restored.getSelectedTypes()).containsExactly(MiniGameType.RACING_GAME);
                softly.assertThat(restored.getCompletedTypes()).containsExactly(MiniGameType.CARD_GAME);
                softly.assertThat(restored.roundCount()).isEqualTo(2);
            });
        }

        @Test
        void 끝난_게임의_점수와_순위가_원래와_같다() {
            // given
            final GameSession original = 게임_하나를_끝낸_세션();

            // when
            final Playable restoredGame = 복원한다(original).findCompletedGame(MiniGameType.CARD_GAME);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(restoredGame.getScores().get(꾹이).getValue()).isEqualTo(20);
                softly.assertThat(restoredGame.getScores().get(루키).getValue()).isEqualTo(-10);
                softly.assertThat(restoredGame.getResult().getPlayerRank(꾹이)).isEqualTo(1);
                softly.assertThat(restoredGame.getResult().getPlayerRank(루키)).isEqualTo(2);
            });
        }

        @Test
        void 끝난_게임_참가자의_색상이_원래와_같다() {
            // given
            final GameSession original = 게임_하나를_끝낸_세션();

            // when
            final Playable restoredGame = 복원한다(original).findCompletedGame(MiniGameType.CARD_GAME);

            // then
            assertThat(restoredGame.getScores().keySet())
                    .extracting(Gamer::getName, Gamer::getUserId, Gamer::getColorIndex)
                    .containsExactly(tuple("꾹이", 1L, 3), tuple("루키", null, 5));
        }

        @Test
        void 게임_중에_뜬_스냅샷은_상태를_그대로_두고_진행_중인_게임을_빼고_담는다() {
            // given
            final GameSession original = 게임_하나를_끝낸_세션();
            original.startNextGame(HOST, List.of(꾹이, 루키));

            // when
            final GameSessionSnapshot snapshot = original.toSnapshot();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(snapshot.status()).isEqualTo(GameSessionStatus.PLAYING);
                softly.assertThat(snapshot.pendingGames()).isEmpty();
                softly.assertThat(snapshot.completedGames())
                        .extracting(GameSessionSnapshot.CompletedGameSnapshot::type)
                        .containsExactly(MiniGameType.CARD_GAME);
            });
        }

        @Test
        void 진행_중이던_게임을_넘기면_그_게임을_이어서_끝낼_수_있다() {
            // given
            final GameSession original = 게임_하나를_끝낸_세션();
            original.startNextGame(HOST, List.of(꾹이, 루키));
            final Playable playingGame = game(MiniGameType.RACING_GAME);

            // when
            final GameSession restored = GameSession.restore(original.toSnapshot(), StubPlayable::new, playingGame);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(restored.getLastStartedGame()).isSameAs(playingGame);
                softly.assertThat(restored.getCompletedTypes())
                        .containsExactly(MiniGameType.CARD_GAME, MiniGameType.RACING_GAME);
                softly.assertThat(restored.roundCount()).isEqualTo(2);
            });

            // when
            restored.finishCurrentGame();

            // then
            assertThat(restored.getStatus()).isEqualTo(GameSessionStatus.DONE);
        }

        @Test
        void 게임_중인_스냅샷을_진행_중이던_게임_없이는_복원할_수_없다() {
            // given
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));

            // when & then
            assertCoffeeShoutException(() -> 복원한다(session), GlobalErrorCode.INTERNAL_SERVER_ERROR);
        }

        @Test
        void 게임_중에_바뀐_호스트는_스냅샷에_담긴다() {
            // given
            session.replaceGames(HOST, List.of(game(MiniGameType.CARD_GAME)));
            session.startNextGame(HOST, List.of(HOST, GUEST));

            // when
            session.updateHost(GUEST);

            // then
            assertThat(session.toSnapshot().host().name()).isEqualTo(GUEST.getName());
        }

        @Test
        void 복원한_세션은_대기_중인_다음_게임을_시작할_수_있다() {
            // given
            final GameSession restored = 복원한다(게임_하나를_끝낸_세션());

            // when
            final Playable started = restored.startNextGame(HOST, List.of(꾹이, 루키));

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(started.getMiniGameType()).isEqualTo(MiniGameType.RACING_GAME);
                softly.assertThat(((StubPlayable) started).getSetUpGamers()).containsExactly(꾹이, 루키);
                softly.assertThat(restored.getStatus()).isEqualTo(GameSessionStatus.PLAYING);
            });
        }

        @Test
        void 복원한_끝난_게임은_다시_시작할_수_없다() {
            // given
            final Playable restoredGame = 복원한다(게임_하나를_끝낸_세션()).findCompletedGame(MiniGameType.CARD_GAME);

            // when & then
            assertCoffeeShoutException(
                    () -> restoredGame.setUp(List.of(꾹이, 루키)), GlobalErrorCode.INTERNAL_SERVER_ERROR);
        }
    }
}

package coffeeshout.cardgame.infra.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.GameModuleIntegrationTest;
import coffeeshout.cardgame.domain.CardGame;
import coffeeshout.cardgame.domain.card.CardGameRandomDeckGenerator;
import coffeeshout.cardgame.domain.event.SelectCardCommandEvent;
import coffeeshout.cardgame.infra.CardGameStreamKey;
import coffeeshout.fixture.CardGameFake;
import coffeeshout.fixture.RoomEventStreamFixture;
import coffeeshout.fixture.RoomFixture;
import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.redis.room.RoomEventStream;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.minigame.domain.GameSession;
import coffeeshout.minigame.domain.GameSessionRepository;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.player.Player;
import coffeeshout.room.domain.repository.RoomRepository;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;

class CardSelectStreamProducerTest extends GameModuleIntegrationTest {

    @Autowired
    RoomRepository roomRepository;

    @Autowired
    GameSessionRepository gameSessionRepository;

    @Autowired
    StreamPublisher streamPublisher;

    @Autowired
    RedisTemplate<String, Object> redisTemplate;

    @Autowired
    RoomEventStreamFixture roomEventStreamFixture;

    private JoinCode joinCode;
    private String cardGameStreamKey;

    @BeforeEach
    void setUp() {
        Room room = RoomFixture.호스트_꾹이();
        Player host = room.getHost();

        // 카드 게임을 start 상태로 전환한다.
        CardGame cardGame = new CardGameFake(new CardGameRandomDeckGenerator());
        cardGame.startPlay();

        // 모든 플레이어를 Ready 상태로 전환한다.
        for (final Player player : room.getPlayers()) {
            player.updateReadyState(true);
        }
        roomRepository.save(room);

        // 게임 대기열은 GameSession이 소유한다(ADR-0025) — 세션에 게임을 싣고 시작한다.
        final Gamer hostGamer = Gamer.guest(host.getName().value());
        final GameSession session = new GameSession(room.getJoinCode(), hostGamer);
        session.replaceGames(hostGamer, List.of(cardGame));
        session.startNextGame(hostGamer, room.getGamers());
        gameSessionRepository.save(session);

        joinCode = room.getJoinCode();

        roomEventStreamFixture.방을_소유하고_스트림을_연다(joinCode.getValue());
        cardGameStreamKey = RoomEventStream.key(joinCode.getValue());
    }

    @Nested
    class 카드선택_브로드캐스트_테스트 {

        @Test
        void 카드선택_이벤트를_성공적으로_브로드캐스트한다() {
            // given
            String playerName = "꾹이";
            Integer cardIndex = 0;
            SelectCardCommandEvent event = new SelectCardCommandEvent(joinCode.getValue(), playerName, cardIndex);

            // when
            streamPublisher.publish(CardGameStreamKey.SELECT_BROADCAST, event);

            // then
            await().atMost(Duration.ofSeconds(5))
                    .pollInterval(Duration.ofMillis(100))
                    .untilAsserted(() -> {
                        Long streamSize = redisTemplate.opsForStream().size(cardGameStreamKey);
                        assertThat(streamSize).isGreaterThan(0);
                    });
        }

        @Test
        void 여러_플레이어가_카드를_선택해도_모두_올바르게_처리된다() {
            // given
            String[] playerNames = {"꾹이", "루키", "엠제이"};
            Integer[] cardIndexes = {0, 1, 2};

            // when
            for (int i = 0; i < playerNames.length; i++) {
                SelectCardCommandEvent event =
                        new SelectCardCommandEvent(joinCode.getValue(), playerNames[i], cardIndexes[i]);
                streamPublisher.publish(CardGameStreamKey.SELECT_BROADCAST, event);
            }

            // then
            await().atMost(Duration.ofSeconds(5))
                    .pollInterval(Duration.ofMillis(100))
                    .untilAsserted(() -> {
                        Long streamSize = redisTemplate.opsForStream().size(cardGameStreamKey);
                        assertThat(streamSize).isGreaterThanOrEqualTo(3);
                    });
        }
    }
}

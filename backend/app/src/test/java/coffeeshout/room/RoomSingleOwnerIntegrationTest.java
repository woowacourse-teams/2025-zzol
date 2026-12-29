package coffeeshout.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.redis.room.RoomEventStream;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.minigame.domain.MiniGameType;
import coffeeshout.minigame.event.StartMiniGameCommandEvent;
import coffeeshout.minigame.event.dto.MiniGameSelectEvent;
import coffeeshout.minigame.infra.MinigameStreamKey;
import coffeeshout.room.application.service.RoomService;
import coffeeshout.room.domain.event.PlayerReadyEvent;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.support.app.IntegrationTestSupport;
import coffeeshout.support.app.SecondInstance;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class RoomSingleOwnerIntegrationTest extends IntegrationTestSupport {

    private static final String 호스트 = "호스트";
    private static final String 게스트 = "게스트";

    @Autowired
    private RoomService roomService;

    @Autowired
    private GameSessionService gameSessionService;

    @Autowired
    private StreamPublisher streamPublisher;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private SecondInstance secondInstance;

    @BeforeEach
    void startSecondInstance() {
        secondInstance = SecondInstance.start(Map.of(
                "spring.datasource.url", mysql.getJdbcUrl(),
                "spring.datasource.username", mysql.getUsername(),
                "spring.datasource.password", mysql.getPassword(),
                "spring.data.redis.host", valkey.getHost(),
                "spring.data.redis.port", valkey.getMappedPort(6379)));
    }

    @AfterEach
    void stopSecondInstance() {
        secondInstance.close();
    }

    @Test
    void 게임_시작_메시지를_받으면_방을_만든_인스턴스만_게임을_실행한다() {
        // given
        final String joinCode = roomService.createRoom(호스트).room().getJoinCode().getValue();
        roomService.enterRoomAsync(joinCode, 게스트).join();
        streamPublisher.publish(RoomStreamKey.BROADCAST, new PlayerReadyEvent(joinCode, 게스트, true));
        streamPublisher.publish(
                RoomStreamKey.BROADCAST, new MiniGameSelectEvent(joinCode, 호스트, List.of(MiniGameType.CARD_GAME)));
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(gameSessionService.getSelectedTypes(new JoinCode(joinCode)))
                        .containsExactly(MiniGameType.CARD_GAME));

        // when
        streamPublisher.publish(MinigameStreamKey.EVENTS, new StartMiniGameCommandEvent(joinCode, 호스트));

        // then
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(미니게임_기록_수()).isEqualTo(1));
        assertThat(게임을_시작했는가(gameSessionService, joinCode)).isTrue();

        // then
        final GameSessionService secondGameSessionService = secondInstance.getBean(GameSessionService.class);
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(게임을_시작했는가(secondGameSessionService, joinCode)).isFalse();
            softly.assertThat(미니게임_기록_수()).isEqualTo(1);
            softly.assertThat(두_번째_인스턴스가_읽은_방_입력_수()).isZero();
        });
    }

    private boolean 게임을_시작했는가(GameSessionService service, String joinCode) {
        return service.findSession(new JoinCode(joinCode))
                .map(session -> session.getCompletedTypes().contains(MiniGameType.CARD_GAME))
                .orElse(false);
    }

    private double 두_번째_인스턴스가_읽은_방_입력_수() {
        final Counter counter = secondInstance
                .getBean(MeterRegistry.class)
                .find("redis.stream.consumed")
                .tag("stream", RoomEventStream.METRIC_STREAM)
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private int 미니게임_기록_수() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM mini_game_play", Integer.class);
    }
}

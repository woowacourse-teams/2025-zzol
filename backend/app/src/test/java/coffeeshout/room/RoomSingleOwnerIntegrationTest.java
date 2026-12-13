package coffeeshout.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.gamecommon.JoinCode;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 인스턴스 둘이 같은 Valkey를 볼 때, 방을 만든 인스턴스만 그 방의 게임을 실행하는지 검증한다(#1940).
 */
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
        // given: 첫 번째 인스턴스에서 방을 만들고 게임을 시작할 수 있는 상태로 만든다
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

        // then: 방을 만든 인스턴스는 게임을 실행하고 미니게임 기록을 한 번 저장한다
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(미니게임_기록_수()).isEqualTo(1));
        assertThat(게임을_시작했는가(gameSessionService, joinCode)).isTrue();

        // then: 다른 인스턴스는 시작 메시지를 읽고도 그 방의 게임을 실행하지 않는다.
        // 메시지를 아직 읽지 않아서 실행하지 않은 것과 구분하려고, 읽은 것부터 확인한다
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(두_번째_인스턴스가_읽은_미니게임_메시지_수()).isGreaterThanOrEqualTo(1));
        final GameSessionService secondGameSessionService = secondInstance.getBean(GameSessionService.class);
        assertThat(게임을_시작했는가(secondGameSessionService, joinCode)).isFalse();
        assertThat(미니게임_기록_수()).isEqualTo(1);
    }

    private boolean 게임을_시작했는가(GameSessionService service, String joinCode) {
        return service.findSession(new JoinCode(joinCode))
                .map(session -> session.getCompletedTypes().contains(MiniGameType.CARD_GAME))
                .orElse(false);
    }

    // 스트림에서 꺼낸 메시지는 소유 여부와 무관하게 소비 카운터에 잡힌다
    private double 두_번째_인스턴스가_읽은_미니게임_메시지_수() {
        final Counter counter = secondInstance
                .getBean(MeterRegistry.class)
                .find("redis.stream.consumed")
                .tag("stream", MinigameStreamKey.EVENTS.getRedisKey())
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private int 미니게임_기록_수() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM mini_game_play", Integer.class);
    }
}

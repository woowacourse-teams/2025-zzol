package coffeeshout.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.minigame.domain.MiniGameType;
import coffeeshout.minigame.event.dto.MiniGameSelectEvent;
import coffeeshout.room.application.service.RoomQueryService;
import coffeeshout.room.application.service.RoomService;
import coffeeshout.room.domain.RoomStateSnapshot;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.support.app.IntegrationTestSupport;
import coffeeshout.support.app.SecondInstance;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RoomHandoverIntegrationTest extends IntegrationTestSupport {

    private static final String 호스트 = "호스트";
    private static final String 게스트 = "게스트";

    @Autowired
    private RoomQueryService roomQueryService;

    @Autowired
    private GameSessionService gameSessionService;

    private SecondInstance oldInstance;

    @AfterEach
    void stopOldInstance() {
        if (oldInstance != null) {
            oldInstance.close();
        }
    }

    @Test
    void 이전_인스턴스가_내려가면_새_인스턴스가_방을_같은_상태로_이어받는다() {
        // given
        oldInstance = SecondInstance.start(컨테이너_설정());
        final JoinCode joinCode = 이전_인스턴스에서_게임을_고른_방을_만든다();
        final RoomStateSnapshot before = oldInstance
                .getBean(RoomQueryService.class)
                .getByJoinCode(joinCode)
                .toSnapshot();

        // when
        oldInstance.close();
        oldInstance = null;

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(roomQueryService.getByJoinCode(joinCode).toSnapshot())
                    .isEqualTo(before);
            softly.assertThat(gameSessionService.getSelectedTypes(joinCode)).containsExactly(MiniGameType.CARD_GAME);
        });
    }

    private JoinCode 이전_인스턴스에서_게임을_고른_방을_만든다() {
        final RoomService oldRoomService = oldInstance.getBean(RoomService.class);
        final GameSessionService oldGameSessionService = oldInstance.getBean(GameSessionService.class);
        final String joinCodeValue =
                oldRoomService.createRoom(호스트).room().getJoinCode().getValue();
        final JoinCode joinCode = new JoinCode(joinCodeValue);
        oldRoomService.enterRoomAsync(joinCodeValue, 게스트).join();
        oldInstance
                .getBean(StreamPublisher.class)
                .publish(
                        RoomStreamKey.BROADCAST,
                        new MiniGameSelectEvent(joinCodeValue, 호스트, List.of(MiniGameType.CARD_GAME)));
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(oldGameSessionService.getSelectedTypes(joinCode))
                        .containsExactly(MiniGameType.CARD_GAME));
        return joinCode;
    }

    private Map<String, Object> 컨테이너_설정() {
        final Map<String, Object> properties = new HashMap<>();
        properties.put("spring.datasource.url", mysql.getJdbcUrl());
        properties.put("spring.datasource.username", mysql.getUsername());
        properties.put("spring.datasource.password", mysql.getPassword());
        properties.put("spring.data.redis.host", valkey.getHost());
        properties.put("spring.data.redis.port", valkey.getMappedPort(6379));
        return properties;
    }
}

package coffeeshout.room;

import static coffeeshout.support.ExceptionAssertions.assertCoffeeShoutException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.minigame.domain.MiniGameType;
import coffeeshout.minigame.event.dto.MiniGameSelectEvent;
import coffeeshout.room.application.service.RoomQueryService;
import coffeeshout.room.application.service.RoomService;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomErrorCode;
import coffeeshout.room.domain.repository.RoomRepository;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.room.ui.response.PlayerResponse;
import coffeeshout.support.TestStompSession;
import coffeeshout.support.TestStompSession.MessageCollector;
import coffeeshout.support.app.SecondInstance;
import coffeeshout.support.app.WebSocketIntegrationTestSupport;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RoomDistributedConnectionIntegrationTest extends WebSocketIntegrationTestSupport {

    private static final String 호스트 = "호스트";
    private static final String 게스트 = "게스트";

    @Autowired
    private RoomQueryService roomQueryService;

    @Autowired
    private RoomService roomService;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private RoomOwnership roomOwnership;

    @Autowired
    private GameSessionService gameSessionService;

    private SecondInstance owner;
    private JoinCode joinCode;

    @BeforeEach
    void 다른_인스턴스에_방을_만든다() {
        owner = SecondInstance.start(컨테이너_설정());
        final RoomService ownerRoomService = owner.getBean(RoomService.class);
        joinCode = new JoinCode(
                ownerRoomService.createRoom(호스트).room().getJoinCode().getValue());
        ownerRoomService.enterRoomAsync(joinCode.getValue(), 게스트).join();
    }

    @AfterEach
    void 다른_인스턴스를_내린다() {
        if (owner != null) {
            owner.close();
        }
    }

    @Test
    void 소유하지_않은_인스턴스에_붙은_클라이언트도_방_알림을_받는다() throws Exception {
        // given
        final TestStompSession session = createSession(joinCode.getValue(), 게스트);
        final MessageCollector responses = session.subscribe("/topic/room/" + joinCode.getValue());

        // when
        session.send("/app/room/" + joinCode.getValue() + "/update-players");

        // then
        final List<PlayerResponse> players = payloadAsList(responses.get(), PlayerResponse.class);
        assertThat(players).extracting(PlayerResponse::playerName).containsExactly(호스트, 게스트);
    }

    @Test
    void 소유하지_않은_인스턴스에서_방을_조회해도_방을_가져오지_않는다() {
        // when
        final Room room = roomQueryService.getByJoinCode(joinCode);

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(room.getPlayers()).hasSize(2);
            softly.assertThat(roomOwnership.owns(joinCode.getValue())).isFalse();
            softly.assertThat(roomRepository.findByJoinCode(joinCode)).isEmpty();
        });
    }

    @Test
    void 소유하지_않은_인스턴스에서_방에_참가한다() {
        // when
        final Room room =
                roomService.enterRoomAsync(joinCode.getValue(), "게스트둘").join().room();

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(room.getPlayers()).hasSize(3);
            softly.assertThat(owner.getBean(RoomQueryService.class)
                            .getByJoinCode(joinCode)
                            .getPlayers())
                    .hasSize(3);
            softly.assertThat(roomOwnership.owns(joinCode.getValue())).isFalse();
        });
    }

    @Test
    void 소유하지_않은_인스턴스에서_고른_게임을_조회한다() {
        // given
        owner.getBean(StreamPublisher.class)
                .publish(
                        RoomStreamKey.BROADCAST,
                        new MiniGameSelectEvent(joinCode.getValue(), 호스트, List.of(MiniGameType.CARD_GAME)));
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(
                        () -> assertThat(owner.getBean(GameSessionService.class).getSelectedTypes(joinCode))
                                .containsExactly(MiniGameType.CARD_GAME));

        // when & then
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(gameSessionService.getSelectedTypes(joinCode))
                        .containsExactly(MiniGameType.CARD_GAME));
    }

    @Test
    void 소유하지_않은_인스턴스에서_바꾼_방_설정을_소유_인스턴스가_반영한다() {
        // when
        roomService.updateAdjustmentWeight(joinCode.getValue(), 호스트, 0.5);

        // then
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(owner.getBean(RoomQueryService.class)
                                .getByJoinCode(joinCode)
                                .getAdjustmentWeight())
                        .isEqualTo(0.5));
    }

    @Test
    void 소유하지_않은_인스턴스에서도_방_설정_검증은_바로_실패한다() {
        // when & then
        assertCoffeeShoutException(
                () -> roomService.updateAdjustmentWeight(joinCode.getValue(), 게스트, 0.5), RoomErrorCode.NOT_HOST);
    }

    @Test
    void 소유_인스턴스가_내려가면_다음_명령을_받은_인스턴스가_방을_이어받는다() throws Exception {
        // given
        final TestStompSession session = createSession(joinCode.getValue(), 게스트);
        final MessageCollector responses = session.subscribe("/topic/room/" + joinCode.getValue());
        owner.close();
        owner = null;

        // when
        session.send("/app/room/" + joinCode.getValue() + "/update-players");

        // then
        final List<PlayerResponse> players = payloadAsList(responses.get(), PlayerResponse.class);
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(players).extracting(PlayerResponse::playerName).containsExactly(호스트, 게스트);
            softly.assertThat(roomOwnership.owns(joinCode.getValue())).isTrue();
        });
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

package coffeeshout.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.room.application.service.RoomQueryService;
import coffeeshout.room.application.service.RoomService;
import coffeeshout.room.ui.response.PlayerResponse;
import coffeeshout.support.TestStompSession;
import coffeeshout.support.TestStompSession.MessageCollector;
import coffeeshout.support.app.SecondInstance;
import coffeeshout.support.app.WebSocketIntegrationTestSupport;
import coffeeshout.websocket.LoggingSimpMessagingTemplate;
import coffeeshout.websocket.ui.WebSocketResponse;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

class RoomDistributedConnectionIntegrationTest extends WebSocketIntegrationTestSupport {

    private static final String 호스트 = "호스트";
    private static final String 게스트 = "게스트";

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @LocalServerPort
    private int port;

    @Autowired
    private RoomOwnership roomOwnership;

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
        owner.close();
    }

    @Test
    void 방을_가지지_않은_인스턴스에_붙은_클라이언트도_방_알림을_받는다() throws Exception {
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
    void 방을_가진_인스턴스가_보낸_일시_메시지도_받는다() throws Exception {
        // given
        final TestStompSession session = createSession(joinCode.getValue(), 게스트);
        final MessageCollector deltas = session.subscribe("/topic/room/" + joinCode.getValue() + "/worm");

        // when
        owner.getBean(LoggingSimpMessagingTemplate.class)
                .convertAndSendTransient(
                        "/topic/room/" + joinCode.getValue() + "/worm", WebSocketResponse.success("델타"));

        // then
        assertThat(deltas.get().payload()).contains("델타");
    }

    @Test
    void 방을_가지지_않은_인스턴스로_온_조회_요청은_방을_가진_인스턴스가_처리한다() throws Exception {
        // when
        final HttpResponse<String> response = httpClient.send(
                HttpRequest.newBuilder(URI.create(주소("/rooms/" + joinCode.getValue() + "/players")))
                        .GET()
                        .build(),
                BodyHandlers.ofString());

        // then
        final List<PlayerResponse> players = objectMapper.readValue(response.body(), new TypeReference<>() {});
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(response.statusCode()).isEqualTo(200);
            softly.assertThat(players).extracting(PlayerResponse::playerName).containsExactly(호스트, 게스트);
            softly.assertThat(roomOwnership.owns(joinCode.getValue())).isFalse();
        });
    }

    @Test
    void 방을_가지지_않은_인스턴스로_온_참가_요청은_방을_가진_인스턴스가_처리한다() throws Exception {
        // when
        final HttpResponse<String> response = httpClient.send(
                HttpRequest.newBuilder(URI.create(주소("/rooms/" + joinCode.getValue())))
                        .header("Content-Type", "application/json")
                        .POST(BodyPublishers.ofString("{\"playerName\":\"게스트둘\"}"))
                        .build(),
                BodyHandlers.ofString());

        // then
        assertThat(response.statusCode()).isEqualTo(200);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(owner.getBean(RoomQueryService.class)
                                .getByJoinCode(joinCode)
                                .getPlayers())
                        .hasSize(3));
    }

    private String 주소(String path) {
        return "http://localhost:" + port + path;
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

package coffeeshout.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.room.RoomEventStream;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.room.application.service.RoomService;
import coffeeshout.support.TestStompSession;
import coffeeshout.support.TestStompSession.MessageCollector;
import coffeeshout.support.app.SecondInstance;
import coffeeshout.support.app.WebSocketIntegrationTestSupport;
import coffeeshout.websocket.LoggingSimpMessagingTemplate;
import coffeeshout.websocket.ui.WebSocketResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 소유 인스턴스는 운영과 같은 3초 임대로 띄우고, 임대 스케줄러만 멈춰 연장이 갑자기 끊긴 상황을 만든다.
 * 소유를 반납하지 않으므로 다른 인스턴스는 임대 만료로만 방을 가져갈 수 있다. 3.5초 목표는 실행 환경에 흔들리지 않게
 * {@code RoomLeaseConfigTest}가 설정값으로 확인한다.
 */
class RoomTakeoverIntegrationTest extends WebSocketIntegrationTestSupport {

    private static final String 호스트 = "호스트";

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private RoomOwnership roomOwnership;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private SecondInstance owner;
    private String joinCode;

    @BeforeEach
    void 다른_인스턴스에_방을_만든다() {
        owner = SecondInstance.start(소유_인스턴스_설정());
        joinCode = owner.getBean(RoomService.class)
                .createRoom(호스트)
                .room()
                .getJoinCode()
                .getValue();
    }

    @AfterEach
    void 다른_인스턴스를_내린다() {
        owner.close();
    }

    @Test
    void 소유_인스턴스의_연장이_끊기면_다른_인스턴스가_방을_이어받아_닫는다() throws Exception {
        // given
        assertThat(방_조회_상태_코드()).isEqualTo(200);

        // when
        임대_스케줄러().stop();
        방이_넘어갈_때까지_기다린다();

        // then
        final int statusCode = 방_조회_상태_코드();
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(stringRedisTemplate.hasKey(RoomEventStream.key(joinCode)))
                    .isFalse();
            softly.assertThat(statusCode).isEqualTo(404);
        });
    }

    @Test
    void 멈췄다_깨어난_옛_소유자의_결과는_나가지_않고_방을_내려놓는다() throws Exception {
        // given
        final String topic = "/topic/room/" + joinCode;
        final LoggingSimpMessagingTemplate ownerTemplate = owner.getBean(LoggingSimpMessagingTemplate.class);
        final TestStompSession session = createSession(joinCode, 호스트);
        final MessageCollector responses = session.subscribe(topic);
        ownerTemplate.convertAndSend(topic, WebSocketResponse.success("멈추기 전 결과"));
        assertThat(responses.get().payload()).contains("멈추기 전 결과");
        임대_스케줄러().stop();
        방이_넘어갈_때까지_기다린다();

        // when
        ownerTemplate.convertAndSend(topic, WebSocketResponse.success("깨어난 뒤 결과"));

        // then
        responses.assertNoMessage();
        assertThat(방을_들고_있는가()).isTrue();

        // when
        임대_스케줄러().start();

        // then
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> SoftAssertions.assertSoftly(softly -> {
                    softly.assertThat(방을_들고_있는가()).isFalse();
                    softly.assertThat(owner.getBean(RoomService.class).roomExists(joinCode))
                            .isFalse();
                    softly.assertThat(owner.getBean(GameSessionService.class).existsByJoinCode(new JoinCode(joinCode)))
                            .isFalse();
                }));
    }

    private boolean 방을_들고_있는가() {
        return owner.getBean(RoomOwnership.class).owns(joinCode);
    }

    private void 방이_넘어갈_때까지_기다린다() {
        await().atMost(Duration.ofSeconds(5)).until(() -> !roomOwnership.hasOwner(joinCode));
    }

    private ThreadPoolTaskScheduler 임대_스케줄러() {
        return owner.getBean("roomLeaseScheduler", ThreadPoolTaskScheduler.class);
    }

    private int 방_조회_상태_코드() throws IOException, InterruptedException {
        final URI uri = URI.create("http://localhost:" + port + "/rooms/" + joinCode + "/players");
        return httpClient
                .send(HttpRequest.newBuilder(uri).GET().build(), BodyHandlers.discarding())
                .statusCode();
    }

    private Map<String, Object> 소유_인스턴스_설정() {
        final Map<String, Object> properties = new HashMap<>(containerProperties());
        properties.put("room-ownership.ttl", "3s");
        return properties;
    }
}

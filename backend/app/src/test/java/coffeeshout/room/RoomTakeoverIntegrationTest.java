package coffeeshout.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import coffeeshout.cardgame.application.response.MiniGameStateMessage;
import coffeeshout.cardgame.domain.CardGameState;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.room.RoomEventStream;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.minigame.domain.GameSessionStatus;
import coffeeshout.minigame.domain.MiniGameType;
import coffeeshout.minigame.event.StartMiniGameCommandEvent;
import coffeeshout.minigame.event.dto.MiniGameSelectEvent;
import coffeeshout.minigame.infra.MinigameStreamKey;
import coffeeshout.room.application.service.RoomQueryService;
import coffeeshout.room.application.service.RoomService;
import coffeeshout.room.domain.QrCodeStatus;
import coffeeshout.room.domain.RoomState;
import coffeeshout.room.domain.RoomStateSnapshot;
import coffeeshout.room.domain.RoomStateSnapshot.PlayerState;
import coffeeshout.room.domain.event.PlayerReadyEvent;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.room.infra.websocket.PlayerDisconnectionService;
import coffeeshout.support.TestStompSession;
import coffeeshout.support.TestStompSession.MessageCollector;
import coffeeshout.support.app.SecondInstance;
import coffeeshout.support.app.WebSocketIntegrationTestSupport;
import coffeeshout.websocket.LoggingSimpMessagingTemplate;
import coffeeshout.websocket.ui.WebSocketResponse;
import coffeeshout.wormgame.domain.WormGame;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 소유 인스턴스는 운영과 같은 3초 임대로 띄운다. 인스턴스를 내리거나 임대 스케줄러만 멈춰 연장이 끊긴 상황을 만든다.
 * 어느 쪽도 소유를 반납하지 않으므로 다른 인스턴스는 임대 만료로만 방을 가져갈 수 있다. 3.5초 목표는 실행 환경에 흔들리지 않게
 * {@code RoomLeaseConfigTest}가 설정값으로 확인한다.
 */
class RoomTakeoverIntegrationTest extends WebSocketIntegrationTestSupport {

    private static final String 호스트 = "호스트";
    private static final String 게스트 = "게스트";

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private RoomOwnership roomOwnership;

    @Autowired
    private RoomService roomService;

    @Autowired
    private RoomQueryService roomQueryService;

    @Autowired
    private GameSessionService gameSessionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StreamPublisher streamPublisher;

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
    void 소유_인스턴스가_사라지면_다른_인스턴스가_방을_되살려_이어서_처리한다() throws Exception {
        // given
        owner.getBean(RoomService.class).enterRoomAsync(joinCode, 게스트).join();
        streamPublisher.publish(
                RoomStreamKey.BROADCAST, new MiniGameSelectEvent(joinCode, 호스트, List.of(MiniGameType.CARD_GAME)));
        await().atMost(Duration.ofSeconds(5))
                .until(() -> 선택된_게임(owner.getBean(GameSessionService.class)).contains(MiniGameType.CARD_GAME));
        final RoomStateSnapshot before = 방의_상태가_저장될_때까지_기다린다();

        // when
        owner.close();
        streamPublisher.publish(RoomStreamKey.BROADCAST, new PlayerReadyEvent(joinCode, 게스트, true));
        방이_넘어올_때까지_기다린다();

        // then
        final int statusCode = 방_조회_상태_코드();
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(statusCode).isEqualTo(200);
            softly.assertThat(방의_상태(roomQueryService).qrCodeUrl()).isEqualTo(before.qrCodeUrl());
            softly.assertThat(방의_상태(roomQueryService).players())
                    .extracting(PlayerState::name, PlayerState::colorIndex)
                    .containsExactlyElementsOf(before.players().stream()
                            .map(player -> tuple(player.name(), player.colorIndex()))
                            .toList());
            softly.assertThat(선택된_게임(gameSessionService)).containsExactly(MiniGameType.CARD_GAME);
        });
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(방의_상태(roomQueryService).players())
                        .extracting(PlayerState::name, PlayerState::isReady)
                        .containsExactly(tuple(호스트, true), tuple(게스트, true)));

        // when
        roomService.enterRoomAsync(joinCode, "늦은손님").join();

        // then
        assertThat(방의_상태(roomQueryService).players())
                .extracting(PlayerState::name)
                .containsExactly(호스트, 게스트, "늦은손님");
    }

    @Test
    void 마지막_저장_뒤에_지연_삭제된_호스트는_되살린_방과_세션에서도_빠진다() {
        // given
        owner.getBean(RoomService.class).enterRoomAsync(joinCode, 게스트).join();
        방의_상태가_저장될_때까지_기다린다();
        저장_스케줄러().stop();
        owner.getBean(PlayerDisconnectionService.class)
                .handlePlayerDisconnection(joinCode + ":" + 호스트, "session-1", "CLIENT_DISCONNECT");
        await().atMost(Duration.ofSeconds(5))
                .until(() -> 세션_호스트(owner.getBean(GameSessionService.class)).equals(게스트));

        // when
        owner.close();
        방이_넘어올_때까지_기다린다();

        // then
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> SoftAssertions.assertSoftly(softly -> {
                    softly.assertThat(방의_상태(roomQueryService).players())
                            .extracting(PlayerState::name)
                            .containsExactly(게스트);
                    softly.assertThat(방_호스트()).isEqualTo(게스트);
                    softly.assertThat(세션_호스트(gameSessionService)).isEqualTo(게스트);
                }));
    }

    @Test
    void 삭제_이벤트를_남기고_소유자가_사라진_방은_되살린_뒤_메모리에서도_지운다() {
        // given
        방의_상태가_저장될_때까지_기다린다();
        owner.close();

        // when
        streamPublisher.publish(RoomStreamKey.BROADCAST, new RoomLifecycleEvent.Removed(joinCode));

        // then
        await().atMost(Duration.ofSeconds(10)).until(() -> !roomOwnership.hasOwner(joinCode));
        await().atMost(Duration.ofSeconds(5)).until(() -> !roomService.roomExists(joinCode));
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
        방의_상태가_저장될_때까지_기다린다();
        임대_스케줄러().stop();
        방이_넘어올_때까지_기다린다();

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

    @Test
    void 지렁이_게임은_저장한_틱부터_이어지고_결과를_한_번만_저장한다() throws Exception {
        // given
        게임을_시작한다(MiniGameType.WORM_GAME);
        await().atMost(Duration.ofSeconds(10)).until(() -> 저장된_지렁이_틱() > 0);
        저장_스케줄러().stop();

        // when
        owner.close();
        final long savedTick = 저장된_지렁이_틱();
        방이_넘어올_때까지_기다린다();

        // then
        assertThat(gameSessionService.getSession(new JoinCode(joinCode)).getLastStartedGame())
                .isInstanceOfSatisfying(
                        WormGame.class,
                        restored -> assertThat(restored.getTickCount()).isGreaterThanOrEqualTo(savedTick));
        게임이_한_번만_저장된다();
        assertThat(방의_상태(roomQueryService).roomState()).isEqualTo(RoomState.SCORE_BOARD);
    }

    @Test
    void 카드_게임은_라운드를_처음부터_다시_시작하고_한_번만_저장한다() throws Exception {
        // given
        final MessageCollector states =
                createSession(joinCode, 호스트).subscribe("/topic/room/" + joinCode + "/gameState");
        게임을_시작한다(MiniGameType.CARD_GAME);
        카드_게임_상태를_기다린다(states, CardGameState.PLAYING);

        // when
        owner.close();

        // then
        카드_게임_상태를_기다린다(states, CardGameState.FIRST_LOADING);
        카드_게임_상태를_기다린다(states, CardGameState.DONE);
        게임이_한_번만_저장된다();
    }

    @Test
    void 깨어난_옛_소유자가_같은_게임을_끝내도_새_소유자의_방과_결과는_그대로다() {
        // given
        임대_스케줄러().stop();
        게임을_시작한다(MiniGameType.WORM_GAME);
        방이_넘어올_때까지_기다린다();

        // when
        await().atMost(Duration.ofSeconds(20))
                .until(() -> 게임이_끝났는가(owner.getBean(GameSessionService.class)) && 게임이_끝났는가(gameSessionService));
        임대_스케줄러().start();
        await().atMost(Duration.ofSeconds(5)).until(() -> !방을_들고_있는가());

        // then
        게임이_한_번만_저장된다();
        assertThat(roomOwnership.isCurrentOwner(joinCode)).isTrue();

        // when
        streamPublisher.publish(RoomStreamKey.BROADCAST, new RoomLifecycleEvent.HostChanged(joinCode, 게스트));

        // then
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(세션_호스트(gameSessionService)).isEqualTo(게스트));
    }

    private void 게임을_시작한다(MiniGameType type) {
        owner.getBean(RoomService.class).enterRoomAsync(joinCode, 게스트).join();
        streamPublisher.publish(RoomStreamKey.BROADCAST, new PlayerReadyEvent(joinCode, 게스트, true));
        streamPublisher.publish(RoomStreamKey.BROADCAST, new MiniGameSelectEvent(joinCode, 호스트, List.of(type)));
        await().atMost(Duration.ofSeconds(5))
                .until(() -> 선택된_게임(owner.getBean(GameSessionService.class)).contains(type));
        방의_상태가_저장될_때까지_기다린다();
        streamPublisher.publish(MinigameStreamKey.EVENTS, new StartMiniGameCommandEvent(joinCode, 호스트));
    }

    private void 게임이_한_번만_저장된다() {
        await().atMost(Duration.ofSeconds(20))
                .until(() -> 게임이_끝났는가(gameSessionService) && 행의_수("mini_game_result") > 0);
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(행의_수("mini_game_play")).isEqualTo(1);
            softly.assertThat(행의_수("mini_game_result")).isEqualTo(2);
            softly.assertThat(jdbcTemplate.queryForList(
                            "SELECT p.player_name FROM mini_game_result r JOIN player p ON p.id = r.player_id",
                            String.class))
                    .containsExactlyInAnyOrder(호스트, 게스트);
        });
    }

    private int 행의_수(String table) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private long 저장된_지렁이_틱() throws JsonProcessingException {
        final String snapshot = stringRedisTemplate.opsForValue().get(RoomEventStream.snapshotKey(joinCode));
        return snapshot == null
                ? 0
                : new ObjectMapper()
                        .readTree(snapshot)
                        .at("/parts/game/wormGame/tickCount")
                        .asLong();
    }

    private void 카드_게임_상태를_기다린다(MessageCollector states, CardGameState target) {
        await().atMost(Duration.ofSeconds(20))
                .until(() -> payloadAs(states.get(20, TimeUnit.SECONDS), MiniGameStateMessage.class)
                                .cardGameState()
                        == target);
    }

    private boolean 게임이_끝났는가(GameSessionService service) {
        return service.findSession(new JoinCode(joinCode))
                .map(session -> session.getStatus() == GameSessionStatus.DONE)
                .orElse(false);
    }

    private List<MiniGameType> 선택된_게임(GameSessionService service) {
        return service.getSelectedTypes(new JoinCode(joinCode));
    }

    private boolean 방을_들고_있는가() {
        return owner.getBean(RoomOwnership.class).owns(joinCode);
    }

    private void 방이_넘어올_때까지_기다린다() {
        await().atMost(Duration.ofSeconds(10)).until(() -> roomOwnership.owns(joinCode));
    }

    private RoomStateSnapshot 방의_상태가_저장될_때까지_기다린다() {
        final RoomQueryService ownerQueryService = owner.getBean(RoomQueryService.class);
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !방의_상태(ownerQueryService).qrCodeStatus().equals(QrCodeStatus.PENDING)
                        && stringRedisTemplate.opsForStream().size(RoomEventStream.key(joinCode)) == 1);
        return 방의_상태(ownerQueryService);
    }

    private RoomStateSnapshot 방의_상태(RoomQueryService queryService) {
        return queryService.getByJoinCode(new JoinCode(joinCode)).toSnapshot();
    }

    private String 방_호스트() {
        return roomQueryService
                .getByJoinCode(new JoinCode(joinCode))
                .getHost()
                .getName()
                .value();
    }

    private String 세션_호스트(GameSessionService service) {
        return service.getSession(new JoinCode(joinCode)).getHost().getName();
    }

    private ThreadPoolTaskScheduler 저장_스케줄러() {
        return owner.getBean("roomSnapshotScheduler", ThreadPoolTaskScheduler.class);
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

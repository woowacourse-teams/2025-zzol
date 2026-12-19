package coffeeshout.wormgame.infra.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.minigame.domain.GameSession;
import coffeeshout.websocket.LoggingSimpMessagingTemplate;
import coffeeshout.wormgame.application.WormGameService;
import coffeeshout.wormgame.domain.event.WormSnapshotEvent;
import coffeeshout.wormgame.domain.event.WormSnapshotRequestedEvent;
import coffeeshout.wormgame.infra.WormGameStreamKey;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

@ExtendWith(MockitoExtension.class)
class WormSnapshotSubscriptionHandlerTest {

    @Mock
    private GameSessionService gameSessionService;

    @Mock
    private WormGameService wormGameService;

    @Mock
    private LoggingSimpMessagingTemplate messagingTemplate;

    @Mock
    private RoomOwnership roomOwnership;

    @Mock
    private StreamPublisher streamPublisher;

    @InjectMocks
    private WormSnapshotSubscriptionHandler handler;

    private final Principal player = () -> "ABCD:꾹이";

    private SessionSubscribeEvent subscribe(String destination, Principal principal) {
        final SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.SUBSCRIBE);
        accessor.setDestination(destination);
        accessor.setSessionId("session-1");
        accessor.setUser(principal);
        final Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        return new SessionSubscribeEvent(this, message, principal);
    }

    @Test
    void 델타_토픽을_구독하면_그_세션에만_스냅샷을_보낸다() {
        // given
        given(roomOwnership.owns("ABCD")).willReturn(true);
        given(gameSessionService.findSession(any())).willReturn(Optional.of(mock(GameSession.class)));
        given(wormGameService.snapshot("ABCD"))
                .willReturn(new WormSnapshotEvent("ABCD", 10L, 50L, Instant.now(), 200.0, List.of()));

        // when
        handler.handleSubscribe(subscribe("/topic/room/ABCD/worm", player));

        // then
        then(messagingTemplate).should().convertAndSendToUser(eq("ABCD:꾹이"), eq("/queue/worm/snapshot"), any());
    }

    @Test
    void 다른_토픽_구독은_무시한다() {
        // when
        handler.handleSubscribe(subscribe("/topic/room/ABCD/worm/state", player));

        // then
        then(messagingTemplate).should(never()).convertAndSendToUser(anyString(), anyString(), any());
    }

    @Test
    void 세션이_없으면_보내지_않는다() {
        // given
        given(roomOwnership.owns("ABCD")).willReturn(true);
        given(gameSessionService.findSession(any())).willReturn(Optional.empty());

        // when
        handler.handleSubscribe(subscribe("/topic/room/ABCD/worm", player));

        // then
        then(messagingTemplate).should(never()).convertAndSendToUser(anyString(), anyString(), any());
    }

    @Test
    void 방을_소유하지_않은_인스턴스는_소유_인스턴스에_스냅샷을_요청한다() {
        // given
        given(roomOwnership.owns("ABCD")).willReturn(false);

        // when
        handler.handleSubscribe(subscribe("/topic/room/ABCD/worm", player));

        // then
        final ArgumentCaptor<WormSnapshotRequestedEvent> captor =
                ArgumentCaptor.forClass(WormSnapshotRequestedEvent.class);
        SoftAssertions.assertSoftly(softly -> {
            softly.check(() -> then(streamPublisher).should().publish(eq(WormGameStreamKey.EVENTS), captor.capture()));
            softly.assertThat(captor.getValue().principalName()).isEqualTo("ABCD:꾹이");
            softly.check(() ->
                    then(messagingTemplate).should(never()).convertAndSendToUser(anyString(), anyString(), any()));
        });
    }
}

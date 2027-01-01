package coffeeshout.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import coffeeshout.websocket.outbound.OutboundMessage;
import coffeeshout.websocket.outbound.OutboundRelay;
import coffeeshout.websocket.ui.WebSocketResponse;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.SimpMessagingTemplate;

@ExtendWith(MockitoExtension.class)
class LoggingSimpMessagingTemplateTest {

    @Mock
    private SimpMessagingTemplate simpMessagingTemplate;

    @Mock
    private WsRecoveryService wsRecoveryService;

    @Mock
    private ObjectProvider<OutboundRelay> outboundRelay;

    @InjectMocks
    private LoggingSimpMessagingTemplate template;

    @Test
    void transient_전송은_방_토픽이어도_복구_저장을_거치지_않는다() {
        // given — 고빈도 게임 델타는 복구 버퍼를 오염시키므로 저장 없이 보낸다
        final String destination = "/topic/room/ABCD/worm";
        final WebSocketResponse<String> payload = WebSocketResponse.success("delta");

        // when
        template.convertAndSendTransient(destination, payload);

        // then
        then(wsRecoveryService).should(never()).save(anyString(), anyString(), any(), anyString());
        then(simpMessagingTemplate).should().convertAndSend(eq(destination), any(WebSocketResponse.class));
    }

    @Test
    void 중계가_있으면_직렬화한_메시지를_다른_인스턴스로_넘긴다() {
        // given
        final OutboundRelay relay = mock(OutboundRelay.class);
        given(outboundRelay.getIfAvailable()).willReturn(relay);
        given(simpMessagingTemplate.getMessageConverter()).willReturn(new StringMessageConverter());

        // when
        template.convertAndSendToUser("ABCD:꾹이", "/queue/worm/snapshot", "스냅샷");

        // then
        final ArgumentCaptor<OutboundMessage> captor = ArgumentCaptor.forClass(OutboundMessage.class);
        then(relay).should().relay(captor.capture());
        final OutboundMessage relayed = captor.getValue();
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(relayed.destination()).isEqualTo("/queue/worm/snapshot");
            softly.assertThat(relayed.user()).isEqualTo("ABCD:꾹이");
            softly.assertThat(new String(relayed.payload(), StandardCharsets.UTF_8))
                    .isEqualTo("스냅샷");
            softly.check(() ->
                    then(simpMessagingTemplate).should(never()).convertAndSendToUser(anyString(), anyString(), any()));
        });
    }

    @Test
    void 일시_메시지는_일시_전용_중계로_넘긴다() {
        // given
        final OutboundRelay relay = mock(OutboundRelay.class);
        given(outboundRelay.getIfAvailable()).willReturn(relay);
        given(simpMessagingTemplate.getMessageConverter()).willReturn(new StringMessageConverter());

        // when
        template.convertAndSendTransient("/topic/room/ABCD/worm", "델타");

        // then
        then(relay).should().relayTransient(eq("ABCD"), any(OutboundMessage.class));
        then(relay).should(never()).relay(any(OutboundMessage.class));
    }

    @Nested
    class 방_토픽으로_보낼_때 {

        private static final String DESTINATION = "/topic/room/ABCD";
        private static final String OWNER_ID = "http://10.0.0.1:8080#1";

        private final WebSocketResponse<String> response = WebSocketResponse.success("상태");

        @Mock
        private OutboundRelay relay;

        @BeforeEach
        void setUp() {
            given(outboundRelay.getIfAvailable()).willReturn(relay);
        }

        @Test
        void 방을_가지지_않은_인스턴스는_저장하지도_보내지도_않는다() {
            // given
            given(relay.ownerId("ABCD")).willReturn(Optional.empty());

            // when
            template.convertAndSend(DESTINATION, response);

            // then
            then(wsRecoveryService).shouldHaveNoInteractions();
            then(relay).should(never()).relay(any());
            then(simpMessagingTemplate).shouldHaveNoInteractions();
        }

        @Test
        void 다른_인스턴스가_이어받은_방이면_보내지_않는다() {
            // given
            given(relay.ownerId("ABCD")).willReturn(Optional.of(OWNER_ID));
            given(wsRecoveryService.save("ABCD", DESTINATION, response, OWNER_ID))
                    .willReturn(WsRecoveryService.NOT_OWNER);

            // when
            template.convertAndSend(DESTINATION, response);

            // then
            then(relay).should(never()).relay(any());
            then(simpMessagingTemplate).shouldHaveNoInteractions();
        }

        @Test
        void 복구_저장에_실패해_소유를_확인하지_못하면_보내지_않는다() {
            // given
            given(relay.ownerId("ABCD")).willReturn(Optional.of(OWNER_ID));
            given(wsRecoveryService.save("ABCD", DESTINATION, response, OWNER_ID))
                    .willReturn(null);

            // when
            template.convertAndSend(DESTINATION, response);

            // then
            then(relay).should(never()).relay(any());
            then(simpMessagingTemplate).shouldHaveNoInteractions();
        }

        @Test
        void 소유가_확인되면_복구_스트림_ID를_붙여_보낸다() {
            // given
            given(relay.ownerId("ABCD")).willReturn(Optional.of(OWNER_ID));
            given(simpMessagingTemplate.getMessageConverter()).willReturn(new JacksonJsonMessageConverter());
            given(wsRecoveryService.save("ABCD", DESTINATION, response, OWNER_ID))
                    .willReturn("5-0");

            // when
            template.convertAndSend(DESTINATION, response);

            // then
            final ArgumentCaptor<OutboundMessage> captor = ArgumentCaptor.forClass(OutboundMessage.class);
            then(relay).should().relay(captor.capture());
            assertThat(new String(captor.getValue().payload(), StandardCharsets.UTF_8))
                    .contains("5-0");
        }
    }

    @Test
    void 중계받은_사용자_메시지는_이_인스턴스의_사용자_목적지로_보낸다() {
        // given
        given(simpMessagingTemplate.getUserDestinationPrefix()).willReturn("/user/");
        final OutboundMessage message = new OutboundMessage(
                "/queue/errors", "ABCD:꾹이", "오류".getBytes(StandardCharsets.UTF_8), "text/plain;charset=UTF-8");

        // when
        template.deliverLocally(message);

        // then
        then(simpMessagingTemplate).should().send(eq("/user/ABCD:꾹이/queue/errors"), any(Message.class));
    }

    @Test
    void 중계받은_방_메시지는_같은_목적지로_보낸다() {
        // given
        final OutboundMessage message = new OutboundMessage(
                "/topic/room/ABCD", null, "{}".getBytes(StandardCharsets.UTF_8), "application/json");

        // when
        template.deliverLocally(message);

        // then
        then(simpMessagingTemplate).should().send(eq("/topic/room/ABCD"), any(Message.class));
    }
}

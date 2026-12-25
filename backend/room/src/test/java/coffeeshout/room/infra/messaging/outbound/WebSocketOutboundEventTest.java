package coffeeshout.room.infra.messaging.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import coffeeshout.global.redis.ObjectMapperConfig;
import coffeeshout.websocket.outbound.OutboundMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WebSocketOutboundEventTest {

    private static final String BODY = "{\"success\":true,\"data\":{\"playerName\":\"방0손님\\\"0\\\"😀\",\"x\":-41.6}}";

    private final ObjectMapper objectMapper = new ObjectMapperConfig().redisObjectMapper();

    @Test
    void 본문을_base64로_감싸지_않고_문자열_그대로_싣는다() throws Exception {
        // given
        final WebSocketOutboundEvent event = WebSocketOutboundEvent.from(message(BODY));

        // when
        final String json = objectMapper.writeValueAsString(event);

        // then
        assertThat(objectMapper.readTree(json).get("payload").asText()).isEqualTo(BODY);
    }

    @Test
    void 직렬화했다가_되돌리면_본문_바이트가_같다() throws Exception {
        // given
        final OutboundMessage message = message(BODY);

        // when
        final String json = objectMapper.writeValueAsString(WebSocketOutboundEvent.from(message));
        final OutboundMessage restored =
                objectMapper.readValue(json, WebSocketOutboundEvent.class).toMessage();

        // then
        assertSoftly(softly -> {
            softly.assertThat(restored.payload()).isEqualTo(message.payload());
            softly.assertThat(restored.destination()).isEqualTo(message.destination());
            softly.assertThat(restored.user()).isEqualTo(message.user());
            softly.assertThat(restored.contentType()).isEqualTo(message.contentType());
        });
    }

    private OutboundMessage message(String body) {
        return new OutboundMessage(
                "/topic/room/ABCD/worm", "user-1", body.getBytes(StandardCharsets.UTF_8), "application/json");
    }
}

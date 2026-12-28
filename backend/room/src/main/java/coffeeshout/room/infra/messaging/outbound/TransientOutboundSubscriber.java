package coffeeshout.room.infra.messaging.outbound;

import coffeeshout.websocket.LoggingSimpMessagingTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class TransientOutboundSubscriber implements MessageListener {

    static final String CHANNEL = "room:outbound:transient";

    private final LoggingSimpMessagingTemplate messagingTemplate;
    private final ObjectMapper redisObjectMapper;

    public TransientOutboundSubscriber(
            LoggingSimpMessagingTemplate messagingTemplate,
            @Qualifier("redisObjectMapper") ObjectMapper redisObjectMapper) {
        this.messagingTemplate = messagingTemplate;
        this.redisObjectMapper = redisObjectMapper;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            messagingTemplate.deliverLocally(redisObjectMapper
                    .readValue(message.getBody(), WebSocketOutboundEvent.class)
                    .toMessage());
        } catch (IOException e) {
            log.warn("일시 메시지를 전달하지 못했습니다.", e);
        }
    }
}

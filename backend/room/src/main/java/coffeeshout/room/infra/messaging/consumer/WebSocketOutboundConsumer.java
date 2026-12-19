package coffeeshout.room.infra.messaging.consumer;

import coffeeshout.room.infra.messaging.outbound.WebSocketOutboundEvent;
import coffeeshout.websocket.LoggingSimpMessagingTemplate;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class WebSocketOutboundConsumer implements Consumer<WebSocketOutboundEvent> {

    private final LoggingSimpMessagingTemplate messagingTemplate;

    @Override
    public void accept(WebSocketOutboundEvent event) {
        messagingTemplate.deliverLocally(event.toMessage());
    }
}

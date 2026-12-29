package coffeeshout.room.infra.messaging.consumer;

import coffeeshout.room.domain.event.QrCodeStatusRequestedEvent;
import coffeeshout.room.infra.messaging.handler.QrCodeSubscriptionHandler;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class QrCodeStatusRequestedConsumer implements Consumer<QrCodeStatusRequestedEvent> {

    private final QrCodeSubscriptionHandler qrCodeSubscriptionHandler;

    @Override
    public void accept(QrCodeStatusRequestedEvent event) {
        qrCodeSubscriptionHandler.sendCurrentStatus(event.joinCode());
    }
}

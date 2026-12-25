package coffeeshout.wormgame.infra.messaging.consumer;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.wormgame.domain.event.WormSnapshotRequestedEvent;
import coffeeshout.wormgame.infra.messaging.WormSnapshotSubscriptionHandler;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class WormSnapshotRequestedEventConsumer implements Consumer<WormSnapshotRequestedEvent> {

    private final WormSnapshotSubscriptionHandler wormSnapshotSubscriptionHandler;

    @Override
    public void accept(WormSnapshotRequestedEvent event) {
        wormSnapshotSubscriptionHandler.sendSnapshot(new JoinCode(event.joinCode()), event.principalName());
    }
}

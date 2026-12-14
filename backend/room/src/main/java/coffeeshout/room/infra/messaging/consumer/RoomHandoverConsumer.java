package coffeeshout.room.infra.messaging.consumer;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.room.application.service.RoomCommandService;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RoomHandoverConsumer implements Consumer<RoomLifecycleEvent.HandedOver> {

    private final RoomCommandService roomCommandService;

    @Override
    public void accept(RoomLifecycleEvent.HandedOver event) {
        roomCommandService.evict(new JoinCode(event.joinCode()));
    }
}

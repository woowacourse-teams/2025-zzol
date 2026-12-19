package coffeeshout.room.infra.messaging.consumer;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.room.application.service.RoomCommandService;
import coffeeshout.room.domain.event.AdjustmentWeightUpdateEvent;
import coffeeshout.room.domain.player.PlayerName;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AdjustmentWeightUpdateConsumer implements Consumer<AdjustmentWeightUpdateEvent> {

    private final RoomCommandService roomCommandService;

    @Override
    public void accept(AdjustmentWeightUpdateEvent event) {
        roomCommandService.updateAdjustmentWeight(
                new JoinCode(event.joinCode()), new PlayerName(event.hostName()), event.adjustmentWeight());
    }
}

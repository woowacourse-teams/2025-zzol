package coffeeshout.room.infra.handover;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.ownership.RoomOwnershipLostEvent;
import coffeeshout.room.application.service.RoomCommandService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RoomOwnershipLostListener {

    private final RoomCommandService roomCommandService;
    private final RoomConnectionCloser roomConnectionCloser;

    @EventListener
    public void discardRoom(RoomOwnershipLostEvent event) {
        roomCommandService.discard(new JoinCode(event.joinCode()));
        roomConnectionCloser.closeAll(event.joinCode());
    }
}

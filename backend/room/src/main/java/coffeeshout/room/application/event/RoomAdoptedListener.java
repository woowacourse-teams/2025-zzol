package coffeeshout.room.application.event;

import coffeeshout.room.application.service.DelayedRoomRemovalService;
import coffeeshout.room.domain.RoomState;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RoomAdoptedListener {

    private final DelayedRoomRemovalService delayedRoomRemovalService;

    @EventListener
    public void scheduleRoomRemoval(RoomAdoptedEvent event) {
        if (event.roomState() == RoomState.DONE) {
            delayedRoomRemovalService.scheduleRemoveFinishedRoom(event.joinCode());
            return;
        }
        delayedRoomRemovalService.scheduleRemoveRoom(event.joinCode());
    }
}

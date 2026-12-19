package coffeeshout.room.infra.messaging.consumer;

import coffeeshout.global.exception.custom.BusinessException;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.event.RemoteErrorCode;
import coffeeshout.room.domain.event.RoomJoinResultEvent;
import coffeeshout.room.infra.messaging.RoomEventWaitManager;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RoomJoinResultConsumer implements Consumer<RoomJoinResultEvent> {

    private final RoomEventWaitManager roomEventWaitManager;

    @Override
    public void accept(RoomJoinResultEvent event) {
        if (!roomEventWaitManager.isWaiting(event.requestEventId())) {
            return;
        }
        if (event.succeeded()) {
            roomEventWaitManager.notifySuccess(event.requestEventId(), Room.restore(event.room()));
            return;
        }
        roomEventWaitManager.notifyFailure(
                event.requestEventId(),
                new BusinessException(
                        new RemoteErrorCode(event.errorCode(), event.errorMessage(), event.errorStatus()),
                        event.errorMessage()));
    }
}

package coffeeshout.room.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.room.application.event.RoomAdoptedEvent;
import coffeeshout.room.application.event.RoomAdoptedListener;
import coffeeshout.room.application.service.DelayedRoomRemovalService;
import coffeeshout.room.domain.RoomState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RoomAdoptedListenerTest {

    private static final JoinCode JOIN_CODE = new JoinCode("A4BX");

    private DelayedRoomRemovalService delayedRoomRemovalService;
    private RoomAdoptedListener listener;

    @BeforeEach
    void setUp() {
        delayedRoomRemovalService = mock(DelayedRoomRemovalService.class);
        listener = new RoomAdoptedListener(delayedRoomRemovalService);
    }

    @Test
    void 이어받은_방은_최대_수명_뒤에_삭제되도록_예약한다() {
        // when
        listener.scheduleRoomRemoval(new RoomAdoptedEvent(JOIN_CODE, RoomState.READY));

        // then
        verify(delayedRoomRemovalService).scheduleRemoveRoom(JOIN_CODE);
    }

    @Test
    void 이어받은_방이_끝난_방이면_짧은_지연으로_예약한다() {
        // when
        listener.scheduleRoomRemoval(new RoomAdoptedEvent(JOIN_CODE, RoomState.DONE));

        // then
        verify(delayedRoomRemovalService).scheduleRemoveFinishedRoom(JOIN_CODE);
    }
}

package coffeeshout.room.infra.handover;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.ownership.RoomOwnershipLostEvent;
import coffeeshout.room.application.service.RoomCommandService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class RoomOwnershipLostListenerTest {

    @Test
    void 소유를_잃은_방을_메모리에서_내리고_연결을_끊는다() {
        // given
        final RoomCommandService roomCommandService = mock(RoomCommandService.class);
        final RoomConnectionCloser roomConnectionCloser = mock(RoomConnectionCloser.class);
        final RoomOwnershipLostListener listener =
                new RoomOwnershipLostListener(roomCommandService, roomConnectionCloser);

        // when
        listener.discardRoom(new RoomOwnershipLostEvent("A4BX"));

        // then
        final InOrder inOrder = inOrder(roomCommandService, roomConnectionCloser);
        inOrder.verify(roomCommandService).discard(new JoinCode("A4BX"));
        inOrder.verify(roomConnectionCloser).closeAll("A4BX");
    }
}

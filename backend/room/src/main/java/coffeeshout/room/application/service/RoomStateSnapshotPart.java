package coffeeshout.room.application.service;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.redis.room.RoomSnapshotPart;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomState;
import coffeeshout.room.domain.RoomStateSnapshot;
import coffeeshout.room.domain.repository.RoomRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RoomStateSnapshotPart implements RoomSnapshotPart<RoomStateSnapshot> {

    private final RoomRepository roomRepository;
    private final RoomQueryService roomQueryService;
    private final RoomCommandService roomCommandService;
    private final DelayedRoomRemovalService delayedRoomRemovalService;
    private final QrCodeService qrCodeService;

    @Override
    public String name() {
        return "room";
    }

    @Override
    public Class<RoomStateSnapshot> stateType() {
        return RoomStateSnapshot.class;
    }

    @Override
    public Optional<RoomStateSnapshot> capture(String joinCode) {
        return roomRepository.findByJoinCode(new JoinCode(joinCode)).map(this::capture);
    }

    @Override
    public void restore(String joinCode, RoomStateSnapshot state) {
        roomRepository.save(Room.restore(state));
    }

    @Override
    public void resume(String joinCode) {
        final JoinCode code = new JoinCode(joinCode);
        final Room room = roomQueryService.getByJoinCode(code);
        if (room.getRoomState() == RoomState.DONE) {
            delayedRoomRemovalService.scheduleRemoveFinishedRoom(code);
            return;
        }
        delayedRoomRemovalService.scheduleRemoveRoom(code);
        if (room.getQrCode().isPending()) {
            qrCodeService.generateQrCodeAsync(joinCode);
        }
    }

    @Override
    public void discard(String joinCode) {
        roomCommandService.discard(new JoinCode(joinCode));
    }

    private RoomStateSnapshot capture(Room room) {
        synchronized (room) {
            return room.toSnapshot();
        }
    }
}

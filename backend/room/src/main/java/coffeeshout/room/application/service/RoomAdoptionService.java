package coffeeshout.room.application.service;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.room.application.event.RoomAdoptedEvent;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomStateSnapshot;
import coffeeshout.room.domain.repository.RoomRepository;
import coffeeshout.room.domain.repository.RoomStateSnapshotStore;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class RoomAdoptionService {

    private final RoomRepository roomRepository;
    private final RoomStateSnapshotStore roomStateSnapshotStore;
    private final RoomOwnership roomOwnership;
    private final ApplicationEventPublisher eventPublisher;

    public Optional<Room> adopt(JoinCode joinCode) {
        if (roomStateSnapshotStore.find(joinCode).isEmpty()) {
            return Optional.empty();
        }
        final Optional<Room> restored = restoreIfUnowned(joinCode);
        if (restored.isEmpty()) {
            return roomRepository.findByJoinCode(joinCode);
        }
        final Room room = restored.get();
        log.info("JoinCode[{}] 다른 인스턴스가 넘긴 방을 이어받았습니다: roomState={}", joinCode, room.getRoomState());
        eventPublisher.publishEvent(new RoomAdoptedEvent(joinCode, room.getRoomState()));
        return restored;
    }

    private synchronized Optional<Room> restoreIfUnowned(JoinCode joinCode) {
        if (roomRepository.findByJoinCode(joinCode).isPresent() || !roomOwnership.claim(joinCode.getValue())) {
            return Optional.empty();
        }
        try {
            final Optional<RoomStateSnapshot> snapshot = roomStateSnapshotStore.find(joinCode);
            if (snapshot.isEmpty()) {
                roomOwnership.release(joinCode.getValue());
                return Optional.empty();
            }
            return Optional.of(roomRepository.save(Room.restore(snapshot.get())));
        } catch (RuntimeException e) {
            roomOwnership.release(joinCode.getValue());
            throw e;
        }
    }
}

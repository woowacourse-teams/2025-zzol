package coffeeshout.global.redis.room;

import coffeeshout.global.ownership.RoomOwnership;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class RoomSnapshotService {

    private final RoomOwnership roomOwnership;
    private final RoomEventSubscriber roomEventSubscriber;
    private final RoomSnapshotStore roomSnapshotStore;
    private final List<RoomSnapshotPart<?>> parts;

    @Qualifier("redisObjectMapper")
    private final ObjectMapper objectMapper;

    @Scheduled(fixedDelayString = "${redis.room-events.snapshot-interval}", scheduler = "roomSnapshotScheduler")
    public void saveSnapshots() {
        roomEventSubscriber.progresses().forEach((joinCode, progress) -> {
            try {
                saveSnapshot(joinCode, progress);
            } catch (RuntimeException e) {
                log.warn("방 스냅샷을 저장하지 못했습니다. 다음 주기에 다시 저장합니다: joinCode={}", joinCode, e);
            }
        });
    }

    @Scheduled(fixedDelayString = "${room-ownership.takeover-interval}", scheduler = "roomTakeoverScheduler")
    public void takeOverExpiredRooms() {
        roomOwnership.takeExpiredRooms().forEach((joinCode, ownerId) -> {
            try {
                takeOver(joinCode, ownerId);
            } catch (RuntimeException e) {
                log.error("방을 이어받지 못했습니다: joinCode={}", joinCode, e);
            }
        });
    }

    private void saveSnapshot(String joinCode, RoomEventProgress progress) {
        progress.readIfIdle(lastId -> capture(joinCode, lastId))
                .ifPresent(snapshot -> roomSnapshotStore.save(joinCode, progress.ownerId(), snapshot));
    }

    private Optional<RoomSnapshot> capture(String joinCode, String lastId) {
        final Map<String, Object> states = new HashMap<>();
        for (RoomSnapshotPart<?> part : parts) {
            final Optional<?> state = part.capture(joinCode);
            if (state.isEmpty()) {
                return Optional.empty();
            }
            states.put(part.name(), state.get());
        }
        return Optional.of(new RoomSnapshot(lastId, states));
    }

    private void takeOver(String joinCode, String ownerId) {
        final RoomSnapshot snapshot = roomSnapshotStore.find(joinCode).orElse(null);
        if (snapshot == null || !tryRestore(joinCode, snapshot)) {
            log.warn("되살릴 수 없어 이어받은 방을 닫습니다: joinCode={}", joinCode);
            roomOwnership.unregister(joinCode, ownerId);
            return;
        }
        roomOwnership.hold(joinCode, ownerId);
        parts.forEach(part -> resume(part, joinCode));
        roomEventSubscriber.subscribe(joinCode, ReadOffset.from(snapshot.lastId()));
        log.info("소유자가 사라진 방을 이어받았습니다: joinCode={}, lastId={}", joinCode, snapshot.lastId());
    }

    private boolean tryRestore(String joinCode, RoomSnapshot snapshot) {
        try {
            parts.forEach(part -> restore(part, joinCode, snapshot.parts().get(part.name())));
            return true;
        } catch (RuntimeException e) {
            log.error("스냅샷으로 방을 되살리지 못했습니다: joinCode={}", joinCode, e);
            parts.forEach(part -> part.discard(joinCode));
            return false;
        }
    }

    private <S> void restore(RoomSnapshotPart<S> part, String joinCode, Object state) {
        if (state == null) {
            throw new IllegalStateException("스냅샷에 없는 상태입니다: " + part.name());
        }
        part.restore(joinCode, objectMapper.convertValue(state, part.stateType()));
    }

    private void resume(RoomSnapshotPart<?> part, String joinCode) {
        try {
            part.resume(joinCode);
        } catch (RuntimeException e) {
            log.error("이어받은 방의 타이머를 되살리지 못했습니다: joinCode={}, part={}", joinCode, part.name(), e);
        }
    }
}

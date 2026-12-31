package coffeeshout.fixture;

import coffeeshout.fixture.RoomSnapshotPartFake.HandledEvents;
import coffeeshout.global.redis.room.RoomSnapshotPart;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

public class RoomSnapshotPartFake implements RoomSnapshotPart<HandledEvents> {

    private final Function<String, List<String>> handledEvents;
    private final Map<String, List<String>> restored = new ConcurrentHashMap<>();
    private final Set<String> resumed = ConcurrentHashMap.newKeySet();
    private final Set<String> skipped = ConcurrentHashMap.newKeySet();
    private final Set<String> broken = ConcurrentHashMap.newKeySet();

    public RoomSnapshotPartFake(Function<String, List<String>> handledEvents) {
        this.handledEvents = handledEvents;
    }

    public void 저장하지_않는다(String joinCode) {
        skipped.add(joinCode);
    }

    public void 복원에_실패한다(String joinCode) {
        broken.add(joinCode);
    }

    public Optional<List<String>> 복원한_이벤트(String joinCode) {
        return Optional.ofNullable(restored.get(joinCode));
    }

    public boolean 타이머를_되살렸는가(String joinCode) {
        return resumed.contains(joinCode);
    }

    @Override
    public String name() {
        return "fake";
    }

    @Override
    public Class<HandledEvents> stateType() {
        return HandledEvents.class;
    }

    @Override
    public Optional<HandledEvents> capture(String joinCode) {
        return skipped.contains(joinCode)
                ? Optional.empty()
                : Optional.of(new HandledEvents(handledEvents.apply(joinCode)));
    }

    @Override
    public void restore(String joinCode, HandledEvents state) {
        restored.put(joinCode, state.eventIds());
        if (broken.contains(joinCode)) {
            throw new IllegalStateException("의도된 복원 실패");
        }
    }

    @Override
    public void resume(String joinCode) {
        resumed.add(joinCode);
    }

    @Override
    public void discard(String joinCode) {
        restored.remove(joinCode);
    }

    public record HandledEvents(List<String> eventIds) {}
}

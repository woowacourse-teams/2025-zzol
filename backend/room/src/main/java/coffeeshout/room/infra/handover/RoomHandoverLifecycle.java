package coffeeshout.room.infra.handover;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomState;
import coffeeshout.room.domain.repository.RoomRepository;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class RoomHandoverLifecycle implements SmartLifecycle {

    private static final Duration POLL_INTERVAL = Duration.ofMillis(200);

    private final RoomOwnership roomOwnership;
    private final RoomRepository roomRepository;
    private final StreamPublisher streamPublisher;
    private final RoomConnectionCloser roomConnectionCloser;
    private final Duration drainTimeout;

    private final Set<String> requested = new HashSet<>();
    private final Set<String> disconnected = new HashSet<>();

    private volatile boolean running = false;

    public RoomHandoverLifecycle(
            RoomOwnership roomOwnership,
            RoomRepository roomRepository,
            StreamPublisher streamPublisher,
            RoomConnectionCloser roomConnectionCloser,
            @Value("${spring.lifecycle.timeout-per-shutdown-phase}") Duration drainTimeout) {
        this.roomOwnership = roomOwnership;
        this.roomRepository = roomRepository;
        this.streamPublisher = streamPublisher;
        this.roomConnectionCloser = roomConnectionCloser;
        this.drainTimeout = drainTimeout;
    }

    @Override
    public void start() {
        running = true;
    }

    @Override
    public void stop() {
        stop(() -> {});
    }

    @Override
    public void stop(Runnable callback) {
        try {
            drain();
        } finally {
            running = false;
            callback.run();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }

    @Override
    public boolean isPauseable() {
        return false;
    }

    private void drain() {
        roomOwnership.startHandover();
        final CompletableFuture<Void> drained = new CompletableFuture<>();
        final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
        try {
            executor.scheduleWithFixedDelay(
                    () -> completeIfDrained(drained), 0, POLL_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
            drained.get(drainTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("제한 시간 안에 넘기지 못한 방이 남았습니다: joinCodes={}", roomOwnership.ownedJoinCodes());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            log.error("방 이관을 마치지 못했습니다", e);
        } finally {
            executor.shutdownNow();
        }
    }

    private void completeIfDrained(CompletableFuture<Void> drained) {
        try {
            if (drainOnce()) {
                drained.complete(null);
            }
        } catch (RuntimeException e) {
            log.warn("방 이관 중 오류가 났습니다. 다음 주기에 다시 시도합니다", e);
        }
    }

    boolean drainOnce() {
        for (String joinCode : roomOwnership.ownedJoinCodes()) {
            if (!requested.contains(joinCode) && !isPlaying(joinCode)) {
                requestHandover(joinCode);
            }
        }
        for (String joinCode : requested) {
            if (!disconnected.contains(joinCode) && !roomOwnership.owns(joinCode)) {
                disconnect(joinCode);
            }
        }
        return roomOwnership.ownedJoinCodes().isEmpty();
    }

    private boolean isPlaying(String joinCode) {
        return roomRepository
                .findByJoinCode(new JoinCode(joinCode))
                .map(Room::getRoomState)
                .filter(roomState -> roomState == RoomState.PLAYING)
                .isPresent();
    }

    private void requestHandover(String joinCode) {
        try {
            streamPublisher.publish(RoomStreamKey.BROADCAST, new RoomLifecycleEvent.HandedOver(joinCode));
            requested.add(joinCode);
            log.info("JoinCode[{}] 방을 다른 인스턴스로 넘깁니다", joinCode);
        } catch (RuntimeException e) {
            log.warn("JoinCode[{}] 이관 이벤트를 발행하지 못했습니다. 다음 주기에 다시 시도합니다", joinCode, e);
        }
    }

    private void disconnect(String joinCode) {
        roomConnectionCloser.closeAll(joinCode);
        disconnected.add(joinCode);
    }
}

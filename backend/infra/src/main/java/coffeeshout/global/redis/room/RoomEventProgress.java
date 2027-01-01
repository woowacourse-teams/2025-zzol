package coffeeshout.global.redis.room;

import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

final class RoomEventProgress {

    private final ReentrantLock lock = new ReentrantLock();
    private final String ownerId;
    private String lastId;
    private volatile boolean closed;

    RoomEventProgress(String ownerId, String lastId) {
        this.ownerId = ownerId;
        this.lastId = lastId;
    }

    void handle(String recordId, Runnable handler) {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            handler.run();
            lastId = recordId;
        } finally {
            lock.unlock();
        }
    }

    String ownerId() {
        return ownerId;
    }

    <T> Optional<T> readIfIdle(Function<String, Optional<T>> reader) {
        if (closed || !lock.tryLock()) {
            return Optional.empty();
        }
        try {
            return reader.apply(lastId);
        } finally {
            lock.unlock();
        }
    }

    void close() {
        closed = true;
    }
}

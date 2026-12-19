package coffeeshout.room.domain.event;

import coffeeshout.global.exception.ErrorCode;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.exception.custom.CoffeeShoutException;
import coffeeshout.global.redis.BaseEvent;
import coffeeshout.room.domain.RoomStateSnapshot;
import java.time.Instant;
import java.util.UUID;

public record RoomJoinResultEvent(
        String eventId,
        Instant timestamp,
        String requestEventId,
        RoomStateSnapshot room,
        String errorCode,
        String errorMessage,
        int errorStatus)
        implements BaseEvent {

    public static RoomJoinResultEvent success(String requestEventId, RoomStateSnapshot room) {
        return new RoomJoinResultEvent(
                UUID.randomUUID().toString(), Instant.now(), requestEventId, room, null, null, 0);
    }

    public static RoomJoinResultEvent failure(String requestEventId, Exception exception) {
        final ErrorCode code = exception instanceof CoffeeShoutException coffeeShoutException
                ? coffeeShoutException.getErrorCode()
                : GlobalErrorCode.INTERNAL_SERVER_ERROR;
        final String message = exception instanceof CoffeeShoutException ? exception.getMessage() : code.getMessage();
        return new RoomJoinResultEvent(
                UUID.randomUUID().toString(),
                Instant.now(),
                requestEventId,
                null,
                code.getCode(),
                message,
                code.getStatusCode());
    }

    public boolean succeeded() {
        return room != null;
    }
}

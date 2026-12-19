package coffeeshout.room.domain.event;

import coffeeshout.global.exception.ErrorCode;

public record RemoteErrorCode(String code, String message, int statusCode) implements ErrorCode {

    @Override
    public String getCode() {
        return code;
    }

    @Override
    public String getMessage() {
        return message;
    }

    @Override
    public int getStatusCode() {
        return statusCode;
    }
}

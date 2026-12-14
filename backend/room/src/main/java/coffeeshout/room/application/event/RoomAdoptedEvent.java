package coffeeshout.room.application.event;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.room.domain.RoomState;

public record RoomAdoptedEvent(JoinCode joinCode, RoomState roomState) {}

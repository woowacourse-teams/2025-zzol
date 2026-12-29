package coffeeshout.minigame.event;

import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.minigame.application.GameSessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class GameSessionInitListener {

    private final GameSessionService gameSessionService;

    @EventListener
    public void onRoomCreated(RoomLifecycleEvent.Created event) {
        gameSessionService.initSession(new JoinCode(event.joinCode()), Gamer.guest(event.hostName()));
    }
}

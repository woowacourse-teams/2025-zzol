package coffeeshout.minigame.infra.ownership;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.ownership.RoomOwnershipLostEvent;
import coffeeshout.minigame.application.GameSessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class GameSessionOwnershipLostListener {

    private final GameSessionService gameSessionService;

    @EventListener
    public void discardSession(RoomOwnershipLostEvent event) {
        gameSessionService.discardSession(new JoinCode(event.joinCode()));
    }
}

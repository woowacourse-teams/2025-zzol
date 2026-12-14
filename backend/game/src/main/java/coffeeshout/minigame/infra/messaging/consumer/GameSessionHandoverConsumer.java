package coffeeshout.minigame.infra.messaging.consumer;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.minigame.application.GameSessionService;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class GameSessionHandoverConsumer implements Consumer<RoomLifecycleEvent.HandedOver> {

    private final GameSessionService gameSessionService;

    @Override
    public void accept(RoomLifecycleEvent.HandedOver event) {
        gameSessionService.evictSession(new JoinCode(event.joinCode()));
    }
}
